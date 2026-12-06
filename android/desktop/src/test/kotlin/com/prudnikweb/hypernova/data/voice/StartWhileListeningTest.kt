package com.prudnikweb.hypernova.data.voice

import com.prudnikweb.hypernova.data.voice.HearingPhase.Capturing
import com.prudnikweb.hypernova.data.voice.HearingPhase.Finished
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * `finishThen` with a finger still on the key (owner, 2026-12-06: the New session sheet's Start works while the microphone is
 * on, held or hands-free). It ends a held microphone too, keeps the words, and runs once they've landed.
 * BoxVoiceTest (the voice-typing job's) holds the rest of `finishThen`.
 */
class StartWhileListeningTest {
    private val delays = FakeDelays()
    private var box = ""
    private val sends = mutableListOf<String>()
    private val hearings = mutableListOf<FakeHearing>()
    private val voice = BoxVoice(FakeMemory(), delays) { delays.now }.apply {
        boxText = { box }
        setBoxText = { box = it }
        sendBox = { sends += box }
        micAllowed = { true }
        speechAvailable = true
        startHearing = { FakeHearing(delays.now).also { hearings += it } }
    }
    private val current: FakeHearing get() = hearings.last()

    /** A finger goes down on the key of an empty box and stays there. */
    private fun fingerDown() =
        voice.input(KeyInput.Touch(delays.now, boxHasContent = false, sendAllowed = false, speechAvailable = true, micAllowed = true))

    @Test fun aHeldMicIsEndedAndItsWordsKeptBeforeThen() {
        fingerDown()
        assertEquals(true, voice.fingerDown)
        current.emit(Capturing("", "tidy the imports"))
        var seen: String? = null
        voice.finishThen { seen = box }
        assertFalse(voice.micOpen, "the microphone is no longer open")
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, current.wrapUps)
        assertNull(seen, "it waits for the last words")
        current.emit(Finished("tidy the imports everywhere"))
        assertEquals("tidy the imports everywhere", seen)
        assertEquals("tidy the imports everywhere", box)
        assertEquals(emptyList(), sends, "nothing is sent by voice")
        delays.advance(TalkLimits.BOX_WAIT_MS + 1)
        assertEquals("tidy the imports everywhere", seen)
    }

    @Test fun theFingerLeavingAfterwardsStartsNothing() {
        fingerDown()
        voice.finishThen { }
        assertFalse(voice.micOpen)
        voice.input(KeyInput.Lift(delays.now + 2_000))
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, hearings.size, "no new listening")
        assertEquals(1, current.wrapUps)
        assertEquals(emptyList(), sends)
    }

    @Test fun aHeldMicThatHeardNothingRunsThenWithTheBoxEmptyAndSaysSo() {
        fingerDown()
        var calls = 0
        voice.finishThen { calls++ }
        assertFalse(voice.micOpen)
        assertEquals(1, current.wrapUps)
        current.emit(Finished(""))
        assertEquals(1, calls)
        assertEquals("", box)
        assertEquals(TalkNote.HeardNothing, voice.note)
    }
}
