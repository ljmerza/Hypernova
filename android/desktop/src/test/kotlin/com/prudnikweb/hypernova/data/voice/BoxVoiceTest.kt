package com.prudnikweb.hypernova.data.voice

import com.prudnikweb.hypernova.data.voice.HearingPhase.Capturing
import com.prudnikweb.hypernova.data.voice.HearingPhase.Finished
import com.prudnikweb.hypernova.data.voice.HearingPhase.WrappingUp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class BoxVoiceTest {
    private val delays = FakeDelays()
    private val memory = FakeMemory()
    private var box = ""
    private var sends = mutableListOf<String>()
    private var micRequests = 0
    private val feels = mutableListOf<Feel>()
    private val spoken = mutableListOf<String>()
    private val hearings = mutableListOf<FakeHearing>()
    private var hearingAvailable = true
    private val voice = BoxVoice(memory, delays) { delays.now }.apply {
        boxText = { box }
        setBoxText = { box = it }
        sendBox = { sends += box }
        requestMic = { micRequests++ }
        micAllowed = { true }
        speechAvailable = true
        startHearing = { if (hearingAvailable) FakeHearing(delays.now).also { hearings += it } else null }
        haptic = { feels += it }
        readAloud = { spoken += it }
    }

    private val current: FakeHearing get() = hearings.last()

    private fun press(at: Long = delays.now) =
        voice.input(KeyInput.Touch(at, box.isNotEmpty(), sendAllowed = true, speechAvailable = true, micAllowed = true))

    /** Holds the key and lets go: the mic on an empty box, Send held to add words otherwise. */
    private fun holdAndRelease() {
        press()
        if (voice.keyPhase is KeyPhase.SendDown) voice.input(KeyInput.SendHoldElapsed(delays.now + 400))
        voice.input(KeyInput.Lift(delays.now + 1_000))
    }

    private fun openMic() = voice.input(KeyInput.ReaderStart(adding = false, micAllowed = true))

    @Test fun pressBeginsAndFollows() {
        press()
        assertTrue(voice.micOpen)
        assertTrue(voice.fingerDown)
        assertFalse(voice.openMic)
        assertSame(current, voice.hearing)
        assertEquals(HearingPhase.Warming, voice.hearingPhase)
        assertEquals(listOf(Feel.Began), feels)
        current.emit(Capturing("", "Hello"))
        assertEquals(Capturing("", "Hello"), voice.hearingPhase)
        assertEquals("", box, "the box isn't touched while listening")
    }

    @Test fun wordsLandAfterExistingTextWithTheRightSpace() {
        for ((before, after) in listOf("" to "How are you", "Hello" to "Hello How are you", "Hello " to "Hello How are you")) {
            box = before
            voice.input(KeyInput.ReaderStart(adding = before.isNotEmpty(), micAllowed = true))
            voice.input(KeyInput.End)
            assertEquals(1, current.wrapUps)
            current.emit(Finished("How are you"))
            assertEquals(after, box, "from '$before'")
            assertNull(voice.hearing)
            assertEquals(after, spoken.last())
        }
    }

    @Test fun wrapUpPartialsUpdateTheBoxAndDimRange() {
        box = "Hi"
        holdAndRelease()
        assertFalse(voice.micOpen)
        assertEquals(listOf(Feel.Began, Feel.Kept), feels)
        current.emit(WrappingUp("", 0))
        assertEquals("Hi", box)
        assertTrue(voice.quietWrapUp)
        current.emit(WrappingUp("One two", 4))
        assertFalse(voice.quietWrapUp)
        assertEquals("Hi One two", box)
        assertEquals(7..9, voice.dimRange)
        current.emit(WrappingUp("One two three", 13))
        assertEquals("Hi One two three", box)
        assertNull(voice.dimRange)
        current.emit(Finished("One two three four"))
        assertEquals("Hi One two three four", box)
        assertNull(voice.dimRange)
        assertEquals(listOf("Hi One two three four"), spoken)
    }

    @Test fun wrapUpWithBaseEndingInWhitespace() {
        box = "Hi\n"
        holdAndRelease()
        current.emit(WrappingUp("One two", 4))
        assertEquals("Hi\nOne two", box)
        assertEquals(7..9, voice.dimRange)
    }

    @Test fun anEditWhileWrappingUpWins() {
        box = "Hi"
        holdAndRelease()
        current.emit(WrappingUp("One", 0))
        assertEquals("Hi One", box)
        assertEquals(3..5, voice.dimRange)
        box = "Hi One!"
        current.emit(WrappingUp("One more", 4))
        assertEquals("Hi One!", box)
        assertNull(voice.dimRange)
        current.emit(Finished("One more"))
        assertEquals("Hi One!", box)
    }

    @Test fun theFinalWordsReplaceWhatWasPlaced() {
        holdAndRelease()
        current.emit(WrappingUp("Helo", 0))
        assertEquals("Helo", box)
        current.emit(Finished("Hello world"))
        assertEquals("Hello world", box)
    }

    @Test fun aFinishedHearingWithAFault() {
        box = "Hi"
        holdAndRelease()
        current.emit(Finished("there", TalkFault.MicTaken))
        assertEquals("Hi there", box)
        assertEquals(TalkNote.Fault(TalkFault.MicTaken), voice.note)
    }

    @Test fun aFinishedHearingWithNoText() {
        box = "Hi"
        holdAndRelease()
        current.emit(Finished(""))
        assertEquals("Hi", box)
        assertEquals(TalkNote.HeardNothing, voice.note)
        assertTrue(spoken.isEmpty())
        delays.advance(2_499)
        assertEquals(TalkNote.HeardNothing, voice.note)
        delays.advance(1)
        assertNull(voice.note)
    }

    @Test fun finishedWhileTheFingerIsDownEndsTheGesture() {
        press()
        current.emit(Finished("Time is up", TalkFault.OverLimit))
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals("Time is up", box)
        assertEquals(TalkNote.Fault(TalkFault.OverLimit), voice.note)
        // Lifting later does nothing more.
        voice.input(KeyInput.Lift(delays.now + 2_000))
        assertEquals(0, current.wrapUps)
        assertEquals(KeyPhase.Resting, voice.keyPhase)
    }

    @Test fun finishedDoesNotTouchANewPressOnSend() {
        box = "Hi"
        holdAndRelease()
        val h = current
        press()
        assertTrue(voice.keyPhase is KeyPhase.SendDown)
        h.emit(Finished("there"))
        assertTrue(voice.keyPhase is KeyPhase.SendDown)
        assertEquals("Hi there", box)
    }

    @Test fun notesTimeOutAndReplace() {
        voice.showNote(TalkNote.FirstTip)
        assertEquals(TalkNote.FirstTip, voice.note)
        delays.advance(5_999)
        assertEquals(TalkNote.FirstTip, voice.note)
        delays.advance(1)
        assertNull(voice.note)

        voice.showNote(TalkNote.Fault(TalkFault.MicFailed))
        delays.advance(3_000)
        voice.showNote(TalkNote.MicNeeded(permanentlyOff = false))
        delays.advance(1_000) // the first note's time: the second stays
        assertEquals(TalkNote.MicNeeded(false), voice.note)
        delays.advance(6_999)
        assertEquals(TalkNote.MicNeeded(false), voice.note)
        delays.advance(1)
        assertNull(voice.note)

        voice.showNote(TalkNote.FirstTip)
        voice.dismissNote()
        assertNull(voice.note)
        voice.showNote(TalkNote.HeardNothing)
        delays.advance(6_000)
        assertNull(voice.note)
    }

    @Test fun showingTheSameNoteAgainRestartsItsTime() {
        voice.showNote(TalkNote.HeardNothing)
        delays.advance(2_000)
        voice.showNote(TalkNote.HeardNothing)
        delays.advance(1_000)
        assertEquals(TalkNote.HeardNothing, voice.note)
        delays.advance(1_500)
        assertNull(voice.note)
    }

    @Test fun noteShowTimes() {
        assertEquals(4_000L, TalkNote.Fault(TalkFault.OverLimit).showMs)
        assertEquals(2_500L, TalkNote.HeardNothing.showMs)
        assertEquals(6_000L, TalkNote.FirstTip.showMs)
        assertEquals(8_000L, TalkNote.MicNeeded(true).showMs)
    }

    @Test fun theFirstTipOnceEver() {
        memory.firstTipShown = false
        voice.firstAppearance()
        assertEquals(TalkNote.FirstTip, voice.note)
        assertTrue(memory.firstTipShown)
        voice.dismissNote()
        voice.firstAppearance()
        assertNull(voice.note)
    }

    @Test fun theFirstTipWaitsWhileANoteIsUp() {
        memory.firstTipShown = false
        voice.showNote(TalkNote.HeardNothing)
        voice.firstAppearance()
        assertEquals(TalkNote.HeardNothing, voice.note)
        assertFalse(memory.firstTipShown)
    }

    @Test fun noNoteWhenWordsLandForTheFirstTimeEver() {
        // A memory that has never shown anything: words landing still bring no note.
        holdAndRelease()
        current.emit(Finished("Hello"))
        assertEquals("Hello", box)
        assertNull(voice.note)
        delays.advance(10_000)
        assertNull(voice.note)
        box = ""
        holdAndRelease()
        current.emit(Finished("Again"))
        assertNull(voice.note)
    }

    @Test fun sendWhenReadyAtOnceWithNoHearing() {
        box = "Hi"
        voice.sendWhenReady()
        assertEquals(listOf("Hi"), sends)
    }

    @Test fun sendWhenReadyAtOnceWhileMicOpen() {
        box = "Hi"
        openMic()
        voice.sendWhenReady()
        assertEquals(listOf("Hi"), sends)
    }

    @Test fun panelSendWaitsForTheWords() {
        box = "Hi"
        openMic()
        assertTrue(voice.openMic)
        voice.input(KeyInput.EndAndSend)
        assertEquals(1, current.wrapUps)
        assertTrue(sends.isEmpty())
        current.emit(WrappingUp("there", 5))
        assertTrue(sends.isEmpty())
        current.emit(Finished("there"))
        assertEquals(listOf("Hi there"), sends)
        delays.advance(10_000)
        assertEquals(1, sends.size)
    }

    @Test fun sendWhenReadyGivesUpWaitingAfterBoxWait() {
        box = "Hi"
        openMic()
        voice.input(KeyInput.EndAndSend)
        current.emit(WrappingUp("there", 0))
        delays.advance(3_499)
        assertTrue(sends.isEmpty())
        delays.advance(1)
        assertEquals(listOf("Hi there"), sends)
        current.emit(Finished("there friend"))
        assertEquals(1, sends.size)
        assertEquals("Hi there friend", box)
    }

    @Test fun finishThenAtOnce() {
        var calls = 0
        voice.finishThen { calls++ }
        assertEquals(1, calls)
    }

    @Test fun finishThenEndsAnOpenMicAndWaits() {
        var calls = 0
        openMic()
        voice.finishThen { calls++ }
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, current.wrapUps)
        assertEquals(0, calls)
        current.emit(Finished("Words"))
        assertEquals(1, calls)
        assertEquals("Words", box)
        delays.advance(5_000)
        assertEquals(1, calls)
    }

    @Test fun finishThenWhenTheHearingEndsAtOnce() {
        var seen = ""
        openMic()
        current.finishOnWrapUp = "Quick"
        voice.finishThen { seen = box }
        assertEquals("Quick", seen)
    }

    @Test fun finishThenTimesOut() {
        var calls = 0
        holdAndRelease()
        voice.finishThen { calls++ }
        assertEquals(1, current.wrapUps, "with no open mic, End isn't sent again")
        delays.advance(3_500)
        assertEquals(1, calls)
        current.emit(Finished("late"))
        assertEquals(1, calls)
    }

    // Change 8: finishThen ends a held microphone too.

    @Test fun finishThenWithAFingerOnTheKeyClosesTheMicAndWaitsForTheWords() {
        val seen = mutableListOf<String>()
        press()
        assertTrue(voice.fingerDown)
        val h = current
        voice.finishThen { seen += box }
        assertFalse(voice.micOpen)
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, h.wrapUps)
        assertTrue(seen.isEmpty(), "not before the words land")
        h.emit(WrappingUp("Hello", 0))
        assertTrue(seen.isEmpty(), "not while they're still landing")
        h.emit(Finished("Hello there"))
        assertEquals(listOf("Hello there"), seen)
        delays.advance(TalkLimits.BOX_WAIT_MS * 2)
        assertEquals(1, seen.size, "and not again after the wait")
        assertTrue(sends.isEmpty())
        assertEquals(1, h.wrapUps)
        assertEquals(0, h.discards)
    }

    @Test fun theFingerLeavingAfterFinishThenDoesNothing() {
        var calls = 0
        press()
        val h = current
        voice.finishThen { calls++ }
        voice.input(KeyInput.Lift(delays.now + 100)) // a quick lift: would have left the mic open
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertFalse(voice.micOpen)
        assertEquals(1, hearings.size, "no new hearing")
        assertEquals(1, h.wrapUps)
        assertEquals(0, h.discards)
        h.emit(Finished("Hi"))
        voice.input(KeyInput.Lift(delays.now + 2_000))
        assertEquals(1, hearings.size)
        assertEquals(1, calls)
        assertEquals("Hi", box)
        assertTrue(sends.isEmpty())
    }

    @Test fun finishThenWithAFingerOnSendAddingWords() {
        val seen = mutableListOf<String>()
        box = "Hi"
        press()
        voice.input(KeyInput.SendHoldElapsed(delays.now + 400))
        assertTrue(voice.fingerDown)
        voice.finishThen { seen += box }
        assertFalse(voice.micOpen)
        voice.input(KeyInput.Lift(delays.now + 1_000))
        current.emit(Finished("there"))
        assertEquals(listOf("Hi there"), seen)
        assertEquals(1, hearings.size)
        assertTrue(sends.isEmpty())
    }

    @Test fun finishThenWithAFingerOnTheKeyAndNothingHeard() {
        val seen = mutableListOf<String>()
        box = "Draft"
        press()
        // The box had text, so a press is on Send: hold to add words.
        voice.input(KeyInput.SendHoldElapsed(delays.now + 400))
        assertTrue(voice.fingerDown)
        voice.finishThen { seen += box; assertEquals(TalkNote.HeardNothing, voice.note) }
        assertFalse(voice.micOpen)
        assertEquals(1, current.wrapUps)
        assertTrue(seen.isEmpty())
        current.emit(Finished(""))
        assertEquals(listOf("Draft"), seen)
        assertEquals("Draft", box)
        assertEquals(TalkNote.HeardNothing, voice.note)
        delays.advance(TalkLimits.BOX_WAIT_MS * 2)
        assertEquals(1, seen.size)
        assertTrue(sends.isEmpty())
    }

    @Test fun finishThenWithAFingerOnAnEmptyBoxAndNothingHeard() {
        var calls = 0
        press()
        voice.finishThen { calls++ }
        assertFalse(voice.micOpen)
        assertEquals(1, current.wrapUps)
        current.emit(Finished(""))
        assertEquals(1, calls)
        assertEquals("", box)
        assertEquals(TalkNote.HeardNothing, voice.note)
        assertTrue(sends.isEmpty())
    }

    @Test fun finishThenWithAFingerOnTheKeyTimesOut() {
        var calls = 0
        press()
        voice.finishThen { calls++ }
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, current.wrapUps)
        delays.advance(TalkLimits.BOX_WAIT_MS - 1)
        assertEquals(0, calls)
        delays.advance(1)
        assertEquals(1, calls)
        current.emit(Finished("late"))
        delays.advance(TalkLimits.BOX_WAIT_MS)
        assertEquals(1, calls)
        assertEquals("late", box)
        assertTrue(sends.isEmpty())
    }

    @Test fun finishThenWithAFingerAboutToDropStillKeeps() {
        var calls = 0
        press()
        voice.input(KeyInput.Slide(90f))
        assertTrue(voice.aboutToDrop)
        voice.finishThen { calls++ }
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, current.wrapUps)
        assertEquals(0, current.discards)
        voice.input(KeyInput.Lift(delays.now + 2_000))
        assertEquals(0, current.discards, "letting go afterwards doesn't discard")
        current.emit(Finished("kept"))
        assertEquals("kept", box)
        assertEquals(1, calls)
    }

    @Test fun finishThenWithAFingerOnTheKeyFinishingAtOnce() {
        var seen = ""
        press()
        current.finishOnWrapUp = "Quick"
        voice.finishThen { seen = box }
        assertEquals("Quick", seen)
    }

    @Test fun finishThenWithTheMicClosedDoesNotTouchTheHearing() {
        var calls = 0
        box = "Hi"
        press() // a finger on Send, not on a microphone
        assertTrue(voice.keyPhase is KeyPhase.SendDown)
        voice.finishThen { calls++ }
        assertEquals(1, calls)
        assertTrue(voice.keyPhase is KeyPhase.SendDown, "Send's press is left alone")
        assertTrue(hearings.isEmpty())
        assertTrue(sends.isEmpty())
    }

    @Test fun aPressWhileTheLastIsWrappingUp() {
        box = "Hi"
        holdAndRelease()
        val first = current
        first.emit(WrappingUp("one two", 4))
        assertEquals("Hi one two", box)
        assertTrue(voice.dimRange != null)
        voice.input(KeyInput.Touch(delays.now, boxHasContent = false, sendAllowed = true, speechAvailable = true, micAllowed = true))
        val second = current
        assertTrue(first !== second)
        assertNull(first.watcher)
        assertNull(voice.dimRange)
        // The old one's late words are ignored: its words stay as they stood.
        first.emitLate(Finished("one two three"))
        assertEquals("Hi one two", box)
        assertEquals(HearingPhase.Warming, voice.hearingPhase)
        assertSame(second, voice.hearing)
        voice.input(KeyInput.Lift(delays.now + 1_000))
        second.emit(Finished("four"))
        assertEquals("Hi one two four", box)
    }

    @Test fun aStaleReportIsIgnored() {
        holdAndRelease()
        val first = current
        first.emit(Finished("one"))
        assertNull(voice.hearing)
        first.emitLate(WrappingUp("ghost", 0))
        assertEquals(Finished("one"), voice.hearingPhase)
        assertEquals("one", box)
    }

    @Test fun appLeftWhileListeningKeepsTheWords() {
        press()
        voice.appLeft()
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, current.wrapUps)
        current.emit(Finished("kept"))
        assertEquals("kept", box)
    }

    @Test fun appLeftWhenNotListeningDoesNothing() {
        holdAndRelease()
        voice.appLeft()
        assertEquals(1, current.wrapUps)
    }

    @Test fun boxGoneWhileListeningDiscards() {
        voice.showNote(TalkNote.FirstTip)
        openMic()
        voice.showNote(TalkNote.HeardNothing)
        val h = current
        voice.boxGone()
        assertEquals(1, h.discards)
        assertNull(voice.hearing)
        assertFalse(voice.micOpen)
        delays.advance(10_000)
        assertEquals(TalkNote.HeardNothing, voice.note, "the note timer was cancelled")
    }

    @Test fun boxGoneWhileWrappingUpStopsFollowing() {
        holdAndRelease()
        val h = current
        voice.boxGone()
        assertEquals(0, h.discards)
        assertNull(voice.hearing)
        h.emitLate(Finished("late"))
        assertEquals("", box)
    }

    @Test fun nothingToListenWith() {
        hearingAvailable = false
        press()
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(TalkNote.Fault(TalkFault.NoRecognizer), voice.note)
        assertNull(voice.hearing)
    }

    @Test fun dropDiscards() {
        box = "Hi"
        openMic()
        val h = current
        voice.input(KeyInput.Drop)
        assertTrue(voice.discarded)
        assertEquals(1, h.discards)
        assertNull(voice.hearing)
        assertEquals(HearingPhase.Discarded, voice.hearingPhase)
        assertEquals("Hi", box)
        assertEquals(listOf(Feel.Began, Feel.Dropped), feels)
        // A new one clears it.
        openMic()
        assertFalse(voice.discarded)
    }

    @Test fun slideAwayAndLetGoDiscards() {
        press()
        voice.input(KeyInput.Slide(90f))
        assertTrue(voice.aboutToDrop)
        voice.input(KeyInput.Lift(delays.now + 2_000))
        assertTrue(voice.discarded)
        assertEquals(1, current.discards)
        assertEquals(listOf(Feel.Began, Feel.NearDrop, Feel.Dropped), feels)
    }

    @Test fun aDiscardReportedByTheHearingEndsTheGesture() {
        press()
        current.emit(HearingPhase.Discarded)
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertNull(voice.hearing)
    }

    @Test fun beginningClearsTheNote() {
        voice.showNote(TalkNote.FirstTip)
        press()
        assertNull(voice.note)
    }

    @Test fun requestMicWhenNotAllowed() {
        voice.micAllowed = { false }
        voice.input(KeyInput.Touch(0, false, true, true, voice.micAllowed()))
        assertEquals(1, micRequests)
        assertTrue(hearings.isEmpty())
    }

    @Test fun holdingSendAddsByVoice() {
        box = "Hi"
        press()
        assertTrue(voice.keyPhase is KeyPhase.SendDown)
        voice.input(KeyInput.SendHoldElapsed(400))
        assertTrue(voice.fingerDown)
        voice.input(KeyInput.Lift(450))
        assertEquals(1, current.wrapUps)
        current.emit(Finished("there"))
        assertEquals("Hi there", box)
        assertTrue(sends.isEmpty())
    }

    @Test fun tapOnSendSends() {
        box = "Hi"
        press()
        voice.input(KeyInput.Lift(100))
        assertEquals(listOf("Hi"), sends)
    }

    @Test fun pickRecognizerEveryCombination() {
        for (std in listOf(true, false)) for (dev in listOf(true, false)) {
            val standard = pickRecognizer(SpeechChoice.Standard, std, dev)
            val local = pickRecognizer(SpeechChoice.LocalOnly, std, dev)
            assertEquals(if (std) Recognizer.Standard else if (dev) Recognizer.Local else null, standard, "$std $dev")
            assertEquals(if (dev) Recognizer.Local else null, local, "$std $dev")
        }
    }

    // Change 4: a tap on the key while the last words are landing.

    @Test fun wordsLandingFromTheEndOfListeningUntilTheWordsAreIn() {
        assertFalse(voice.wordsLanding)
        holdAndRelease()
        assertTrue(voice.wordsLanding)
        current.emit(WrappingUp("", 0))
        assertTrue(voice.wordsLanding)
        current.emit(Finished("Hi"))
        assertFalse(voice.wordsLanding)
    }

    @Test fun sendOnceLandedWaitsAndSendsOnce() {
        holdAndRelease()
        voice.sendOnceLanded(needsWords = true)
        voice.sendOnceLanded(needsWords = true)
        voice.sendOnceLanded(needsWords = true)
        assertTrue(sends.isEmpty())
        assertEquals(1, delays.waiting)
        current.emit(Finished("Hello"))
        delays.advance(10_000)
        assertEquals(listOf("Hello"), sends)
    }

    @Test fun sendOnceLandedSendsNothingWhenNothingWasHeardIntoAnEmptyBox() {
        holdAndRelease()
        voice.sendOnceLanded(needsWords = true)
        current.emit(Finished(""))
        assertTrue(sends.isEmpty())
        holdAndRelease()
        voice.sendOnceLanded(needsWords = true)
        delays.advance(TalkLimits.BOX_WAIT_MS)
        assertTrue(sends.isEmpty())
    }

    @Test fun sendOnceLandedWithContentAlreadyThereAlwaysSends() {
        box = "Hello"
        holdAndRelease()
        voice.sendOnceLanded(needsWords = false)
        voice.sendOnceLanded(needsWords = false)
        current.emit(Finished(""))
        assertEquals(listOf("Hello"), sends)
    }

    @Test fun sendOnceLandedTimesOutAfterTheBoxWait() {
        holdAndRelease()
        voice.sendOnceLanded(needsWords = true)
        current.emit(WrappingUp("Hi", 2))
        delays.advance(TalkLimits.BOX_WAIT_MS - 1)
        assertTrue(sends.isEmpty())
        delays.advance(1)
        assertEquals(listOf("Hi"), sends)
        current.emit(Finished("Hi"))
        assertEquals(listOf("Hi"), sends)
    }

    @Test fun sendOnceLandedWithNothingFollowedSendsAtOnceUnlessEmpty() {
        voice.sendOnceLanded(needsWords = true)
        assertTrue(sends.isEmpty())
        box = "Hi"
        voice.sendOnceLanded(needsWords = true)
        assertEquals(listOf("Hi"), sends)
    }

    // Change 6: Edit stops, keeps the words, sends nothing, then hands the box over once.

    @Test fun editKeepsTheWordsAndHandsTheBoxOverOnceTheyLand() {
        for (sendsBox in listOf(true, false)) {
            box = "Hi"
            sends.clear()
            voice.boxSends = sendsBox
            val edits = mutableListOf<String>()
            voice.editBox = { edits += box }
            openMic()
            current.emit(Capturing("there", ""))
            voice.editWhenLanded()
            assertEquals(KeyPhase.Resting, voice.keyPhase)
            assertEquals(1, current.wrapUps)
            assertTrue(edits.isEmpty(), "not before the words land")
            current.emit(WrappingUp("there", 5))
            assertTrue(edits.isEmpty(), "not while they're still landing")
            current.emit(Finished("there"))
            assertEquals("Hi there", box)
            assertEquals(listOf("Hi there"), edits, "once, after the words landed")
            delays.advance(TalkLimits.BOX_WAIT_MS * 2)
            assertEquals(1, edits.size, "and not again later")
            assertTrue(sends.isEmpty())
        }
    }

    @Test fun editAfterTheWaitWhenTheHearingNeverFinishes() {
        var edits = 0
        voice.editBox = { edits++ }
        openMic()
        voice.editWhenLanded()
        delays.advance(TalkLimits.BOX_WAIT_MS - 1)
        assertEquals(0, edits)
        delays.advance(1)
        assertEquals(1, edits)
        current.emit(Finished("late"))
        delays.advance(TalkLimits.BOX_WAIT_MS)
        assertEquals(1, edits)
        assertTrue(sends.isEmpty())
    }

    @Test fun editWhenNothingWasHeard() {
        var edits = 0
        voice.editBox = { edits++ }
        openMic()
        voice.editWhenLanded()
        current.emit(Finished(""))
        assertEquals(1, edits)
        assertEquals("", box)
        assertTrue(sends.isEmpty())
    }

    @Test fun editWhenTheHearingFinishesAtOnce() {
        val edits = mutableListOf<String>()
        voice.editBox = { edits += box }
        openMic()
        current.finishOnWrapUp = "quick"
        voice.editWhenLanded()
        assertEquals(listOf("quick"), edits)
        delays.advance(TalkLimits.BOX_WAIT_MS)
        assertEquals(1, edits.size)
    }

    @Test fun noEditWhenTheBoxLeavesFirst() {
        var edits = 0
        voice.editBox = { edits++ }
        openMic()
        voice.editWhenLanded()
        voice.boxGone()
        delays.advance(TalkLimits.BOX_WAIT_MS * 2)
        current.emitLate(Finished("late"))
        assertEquals(0, edits)
    }

    @Test fun editWithAFingerOnTheKeyStillStopsAndKeeps() {
        var edits = 0
        voice.editBox = { edits++ }
        press()
        assertTrue(voice.fingerDown)
        voice.editWhenLanded()
        assertFalse(voice.micOpen)
        assertEquals(1, current.wrapUps)
        current.emit(Finished("held"))
        assertEquals("held", box)
        assertEquals(1, edits)
        assertTrue(sends.isEmpty())
    }

    @Test fun editDoesNothingWhenTheMicIsClosed() {
        var edits = 0
        voice.editBox = { edits++ }
        voice.editWhenLanded()
        assertEquals(0, edits)
        assertTrue(hearings.isEmpty())
    }

    @Test fun aTapOnTheKeyNeverEdits() {
        var edits = 0
        voice.editBox = { edits++ }
        openMic()
        press()
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        current.emit(Finished("words"))
        delays.advance(TalkLimits.BOX_WAIT_MS)
        assertEquals(0, edits)
        assertTrue(sends.isEmpty())
    }

    @Test fun endAndSendFromAnyOpenMicPhase() {
        openMic()
        voice.endAndSend()
        assertEquals(1, current.wrapUps)
        assertTrue(sends.isEmpty())
        current.emit(Finished("one"))
        assertEquals(listOf("one"), sends)
        box = ""
        press()
        assertTrue(voice.fingerDown)
        voice.endAndSend()
        assertFalse(voice.micOpen)
        assertEquals(1, current.wrapUps)
        current.emit(Finished("two"))
        assertEquals(listOf("one", "two"), sends)
    }
}
