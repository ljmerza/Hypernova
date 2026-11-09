package com.prudnikweb.hypernova.data.voice

import com.prudnikweb.hypernova.data.voice.KeyAction.BeginListening
import com.prudnikweb.hypernova.data.voice.KeyAction.DropListening
import com.prudnikweb.hypernova.data.voice.KeyAction.EndListening
import com.prudnikweb.hypernova.data.voice.KeyAction.Feedback
import com.prudnikweb.hypernova.data.voice.KeyAction.RequestMic
import com.prudnikweb.hypernova.data.voice.KeyAction.SendTheBox
import com.prudnikweb.hypernova.data.voice.KeyPhase.AboutToDrop
import com.prudnikweb.hypernova.data.voice.KeyPhase.OpenMic
import com.prudnikweb.hypernova.data.voice.KeyPhase.Pressing
import com.prudnikweb.hypernova.data.voice.KeyPhase.Resting
import com.prudnikweb.hypernova.data.voice.KeyPhase.SendDown
import kotlin.test.Test
import kotlin.test.assertEquals

class NextKeyStepTest {
    private val pressing = Pressing(1_000, adding = false)
    private val pressingAdding = Pressing(1_000, adding = true)
    private val about = AboutToDrop(1_000, adding = false)
    private val sendDown = SendDown(1_000, sendAllowed = true, voiceOk = true, micAllowed = true)
    private val allPhases: List<KeyPhase> = listOf(Resting, pressing, pressingAdding, about, OpenMic, sendDown)

    private fun touch(content: Boolean = false, send: Boolean = true, speech: Boolean = true, mic: Boolean = true) =
        KeyInput.Touch(5_000, content, send, speech, mic)

    private fun assertNothing(phase: KeyPhase, input: KeyInput) =
        assertEquals(KeyStep(phase), nextKeyStep(phase, input), "$phase / $input")

    private val kept = listOf(EndListening, Feedback(Feel.Kept))
    private val dropped = listOf(DropListening, Feedback(Feel.Dropped))

    @Test fun touchFromRestingWithContentGoesSendDown() {
        assertEquals(
            KeyStep(SendDown(5_000, sendAllowed = false, voiceOk = true, micAllowed = false)),
            nextKeyStep(Resting, touch(content = true, send = false, speech = true, mic = false)),
        )
        assertEquals(
            KeyStep(SendDown(5_000, sendAllowed = true, voiceOk = false, micAllowed = true)),
            nextKeyStep(Resting, touch(content = true, send = true, speech = false, mic = true)),
        )
    }

    @Test fun touchFromRestingEmpty() {
        assertNothing(Resting, touch(speech = false))
        assertNothing(Resting, touch(speech = false, mic = false))
        assertEquals(KeyStep(Resting, listOf(RequestMic)), nextKeyStep(Resting, touch(mic = false)))
        assertEquals(
            KeyStep(Pressing(5_000, false), listOf(BeginListening(false), Feedback(Feel.Began))),
            nextKeyStep(Resting, touch()),
        )
    }

    @Test fun touchWhileOpenMicStops() {
        assertEquals(KeyStep(Resting, kept), nextKeyStep(OpenMic, touch()))
        assertEquals(KeyStep(Resting, kept), nextKeyStep(OpenMic, touch(content = true)))
    }

    @Test fun touchElsewhereNothing() {
        for (p in listOf(pressing, pressingAdding, about, sendDown)) {
            assertNothing(p, touch())
            assertNothing(p, touch(content = true))
        }
    }

    @Test fun slideThresholds() {
        assertNothing(pressing, KeyInput.Slide(80f))
        assertEquals(
            KeyStep(AboutToDrop(1_000, false), listOf(Feedback(Feel.NearDrop))),
            nextKeyStep(pressing, KeyInput.Slide(80.01f)),
        )
        assertEquals(
            KeyStep(AboutToDrop(1_000, true), listOf(Feedback(Feel.NearDrop))),
            nextKeyStep(pressingAdding, KeyInput.Slide(200f)),
        )
        assertNothing(about, KeyInput.Slide(64f))
        assertNothing(about, KeyInput.Slide(79f))
        assertNothing(about, KeyInput.Slide(100f))
        assertEquals(KeyStep(Pressing(1_000, false)), nextKeyStep(about, KeyInput.Slide(63.99f)))
        for (p in listOf(Resting, OpenMic, sendDown)) assertNothing(p, KeyInput.Slide(500f))
        for (p in listOf(Resting, OpenMic, sendDown)) assertNothing(p, KeyInput.Slide(0f))
    }

    @Test fun liftFromPressing() {
        assertEquals(KeyStep(OpenMic), nextKeyStep(pressing, KeyInput.Lift(1_349)))
        assertEquals(KeyStep(Resting, kept), nextKeyStep(pressing, KeyInput.Lift(1_350)))
        assertEquals(KeyStep(Resting, kept), nextKeyStep(pressing, KeyInput.Lift(9_000)))
        assertEquals(KeyStep(Resting, kept), nextKeyStep(pressingAdding, KeyInput.Lift(1_001)))
    }

    @Test fun liftElsewhere() {
        assertEquals(KeyStep(Resting, dropped), nextKeyStep(about, KeyInput.Lift(1_100)))
        assertEquals(KeyStep(Resting, listOf(SendTheBox)), nextKeyStep(sendDown, KeyInput.Lift(1_100)))
        assertEquals(KeyStep(Resting), nextKeyStep(sendDown.copy(sendAllowed = false), KeyInput.Lift(1_100)))
        assertNothing(Resting, KeyInput.Lift(1_100))
        assertNothing(OpenMic, KeyInput.Lift(1_100))
    }

    @Test fun touchTaken() {
        assertEquals(KeyStep(Resting, kept), nextKeyStep(pressing, KeyInput.TouchTaken))
        assertEquals(KeyStep(Resting, kept), nextKeyStep(about, KeyInput.TouchTaken))
        assertEquals(KeyStep(Resting), nextKeyStep(sendDown, KeyInput.TouchTaken))
        assertNothing(Resting, KeyInput.TouchTaken)
        assertNothing(OpenMic, KeyInput.TouchTaken)
    }

    @Test fun sendHoldElapsed() {
        assertEquals(
            KeyStep(Pressing(1_400, true), listOf(BeginListening(true), Feedback(Feel.Began))),
            nextKeyStep(sendDown, KeyInput.SendHoldElapsed(1_400)),
        )
        assertEquals(
            KeyStep(Resting, listOf(RequestMic)),
            nextKeyStep(sendDown.copy(micAllowed = false), KeyInput.SendHoldElapsed(1_400)),
        )
        assertNothing(sendDown.copy(voiceOk = false), KeyInput.SendHoldElapsed(1_400))
        assertNothing(sendDown.copy(voiceOk = false, micAllowed = false), KeyInput.SendHoldElapsed(1_400))
        for (p in listOf(Resting, pressing, about, OpenMic)) assertNothing(p, KeyInput.SendHoldElapsed(1_400))
    }

    @Test fun end() {
        assertEquals(KeyStep(Resting, kept), nextKeyStep(OpenMic, KeyInput.End))
        for (p in listOf(Resting, pressing, pressingAdding, about, sendDown)) assertNothing(p, KeyInput.End)
    }

    @Test fun endAndSend() {
        assertEquals(
            KeyStep(Resting, listOf(EndListening, SendTheBox, Feedback(Feel.Kept))),
            nextKeyStep(OpenMic, KeyInput.EndAndSend),
        )
        for (p in listOf(Resting, pressing, about, sendDown)) assertNothing(p, KeyInput.EndAndSend)
    }

    @Test fun drop() {
        for (p in listOf(OpenMic, pressing, pressingAdding, about)) {
            assertEquals(KeyStep(Resting, dropped), nextKeyStep(p, KeyInput.Drop))
        }
        assertNothing(Resting, KeyInput.Drop)
        assertNothing(sendDown, KeyInput.Drop)
    }

    @Test fun readerStart() {
        assertEquals(
            KeyStep(OpenMic, listOf(BeginListening(false), Feedback(Feel.Began))),
            nextKeyStep(Resting, KeyInput.ReaderStart(adding = false, micAllowed = true)),
        )
        assertEquals(
            KeyStep(OpenMic, listOf(BeginListening(true), Feedback(Feel.Began))),
            nextKeyStep(Resting, KeyInput.ReaderStart(adding = true, micAllowed = true)),
        )
        assertEquals(
            KeyStep(Resting, listOf(RequestMic)),
            nextKeyStep(Resting, KeyInput.ReaderStart(adding = false, micAllowed = false)),
        )
        for (p in listOf(pressing, about, OpenMic, sendDown)) {
            assertNothing(p, KeyInput.ReaderStart(adding = false, micAllowed = true))
            assertNothing(p, KeyInput.ReaderStart(adding = true, micAllowed = false))
        }
    }

    @Test fun listeningOverFromAnywhere() {
        for (p in allPhases) assertEquals(KeyStep(Resting), nextKeyStep(p, KeyInput.ListeningOver))
    }

    @Test fun limitsAreAsSpecified() {
        assertEquals(350L, TalkLimits.HOLD_THRESHOLD_MS)
        assertEquals(400L, TalkLimits.SEND_HOLD_MS)
        assertEquals(1_500L, TalkLimits.LAST_WORDS_MS)
        assertEquals(3_500L, TalkLimits.BOX_WAIT_MS)
        assertEquals(120_000L, TalkLimits.LIMIT_MS)
        assertEquals(105_000L, TalkLimits.COUNTDOWN_FROM_MS)
        assertEquals(80f, TalkLimits.DROP_DISTANCE_DP)
        assertEquals(64f, TalkLimits.UNDROP_DISTANCE_DP)
        assertEquals(1_000L, TalkLimits.QUICK_SESSION_MS)
        assertEquals(5, TalkLimits.QUICK_SESSIONS_MAX)
    }
}
