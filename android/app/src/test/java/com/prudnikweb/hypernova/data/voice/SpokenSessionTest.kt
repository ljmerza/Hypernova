package com.prudnikweb.hypernova.data.voice

import com.prudnikweb.hypernova.data.voice.FakeDelays
import com.prudnikweb.hypernova.data.voice.HearingPhase
import com.prudnikweb.hypernova.data.voice.HearingPhase.Capturing
import com.prudnikweb.hypernova.data.voice.HearingPhase.Finished
import com.prudnikweb.hypernova.data.voice.HearingPhase.WrappingUp
import com.prudnikweb.hypernova.data.voice.Recognizer
import com.prudnikweb.hypernova.data.voice.TalkFault
import com.prudnikweb.hypernova.data.voice.TalkLimits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpokenSessionTest {
    private val delays = FakeDelays()
    private val port = FakePort()
    private val logs = mutableListOf<String>()
    private val phases = mutableListOf<HearingPhase>()

    private val segmentedKey = "android.speech.extra.SEGMENTED_SESSION"
    private val offlineKey = "android.speech.extra.PREFER_OFFLINE"
    private val silenceKey = "android.speech.extras.SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS"

    private fun started(engine: Recognizer = Recognizer.Standard, sdk: Int = 33): SpokenSession {
        delays.advance(1_000)
        val s = SpokenSession(port, delays, { delays.now }, engine, sdk) { logs += it }
        s.watch { phases += it }
        s.begin()
        return s
    }

    /** Plays one recognizer callback, as Android would call it. */
    private fun callback(block: () -> Unit) {
        port.insideCallback = true
        try {
            block()
        } finally {
            port.insideCallback = false
        }
    }

    private val last: HearingPhase get() = phases.last()

    @Test fun firstSessionExtrasOnApi33() {
        started(Recognizer.Standard, 33)
        assertEquals(recognizerExtras(Recognizer.Standard, 33, com.prudnikweb.hypernova.data.voice.ListenStyle.Segmented, TalkLimits.LIMIT_MS), port.opened.single())
        assertEquals("android.speech.extras.SPEECH_INPUT_MINIMUM_LENGTH_MILLIS", port.opened.single()[segmentedKey])
        assertFalse(offlineKey in port.opened.single())
    }

    @Test fun firstSessionExtrasOnApi33Local() {
        started(Recognizer.Local, 33)
        assertEquals(true, port.opened.single()[offlineKey])
        assertTrue(segmentedKey in port.opened.single())
    }

    @Test fun firstSessionExtrasOnApi30() {
        started(Recognizer.Standard, 30)
        val extras = port.opened.single()
        assertFalse(segmentedKey in extras)
        assertEquals(4_000L, extras[silenceKey])
        assertFalse(offlineKey in extras)
    }

    @Test fun firstSessionExtrasOnApi30Local() {
        started(Recognizer.Local, 30)
        val extras = port.opened.single()
        assertEquals(true, extras[offlineKey])
        assertEquals(4_000L, extras[silenceKey])
    }

    @Test fun startedAtIsConstructionTime() {
        delays.advance(5_000)
        val s = SpokenSession(port, delays, { delays.now }, Recognizer.Standard, 33)
        assertEquals(5_000L, s.startedAtMs)
        assertTrue(port.opened.isEmpty(), "nothing opens before begin")
        assertEquals(listOf(TalkLimits.LIMIT_MS), run { s.begin(); delays.requested })
    }

    @Test fun warmingUntilReadyThenCapturing() {
        val s = started()
        assertEquals(listOf<HearingPhase>(HearingPhase.Warming), phases)
        callback { s.partialHeard("   ") }
        assertEquals(HearingPhase.Warming, last)
        callback { s.ready() }
        assertEquals(Capturing("", ""), last)
        callback { s.partialHeard("Hello") }
        assertEquals(Capturing("", "Hello"), last)
        callback { s.segmentHeard("Hello there") }
        assertEquals(Capturing("Hello there", ""), last)
    }

    @Test fun wordsBeforeReadyLeaveWarming() {
        val s = started()
        callback { s.partialHeard("Hi") }
        assertEquals(Capturing("", "Hi"), last)
    }

    @Test fun sessionsRestartThroughDelaysWithWordsKept() {
        val s = started(sdk = 33)
        callback { s.ready() }
        callback { s.partialHeard("Hello there") }
        delays.advance(3_000)
        callback { s.resultsHeard("Hello there") }
        assertEquals(1, port.opened.size, "never reopened from inside the callback")
        assertEquals(Capturing("Hello there", ""), last)
        delays.runDue()
        assertEquals(2, port.opened.size)
        // No segment came: the recognizer doesn't do segmented sessions.
        assertFalse(segmentedKey in port.opened[1])
        assertEquals(4_000L, port.opened[1][silenceKey])
        callback { s.ready() }
        callback { s.partialHeard("How are you") }
        assertEquals(Capturing("Hello there", "how are you"), last)
        delays.advance(3_000)
        callback { s.resultsHeard("How are you") }
        delays.runDue()
        assertEquals(3, port.opened.size)
        s.wrapUp()
        assertEquals(1, port.stops)
        assertEquals(WrappingUp("Hello there how are you", 23), last)
        callback { s.resultsHeard("") }
        assertEquals(Finished("Hello there how are you", null), last)
    }

    @Test fun segmentedSessionsStaySegmented() {
        val s = started(sdk = 34)
        callback { s.ready() }
        callback { s.segmentHeard("One") }
        callback { s.segmentHeard("Two") }
        delays.advance(5_000)
        callback { s.segmentedSessionEnded() }
        delays.runDue()
        assertEquals(2, port.opened.size)
        assertTrue(segmentedKey in port.opened[1])
        s.wrapUp()
        callback { s.segmentedSessionEnded() }
        assertEquals(Finished("One two", null), last)
    }

    @Test fun wrapUpStopsAndWaitsForTheLastWords() {
        val s = started()
        callback { s.ready() }
        callback { s.partialHeard("Almost") }
        s.wrapUp()
        assertEquals(listOf("open", "stop"), port.calls)
        assertEquals(WrappingUp("Almost", 0), last)
        callback { s.partialHeard("Almost done") }
        assertEquals(WrappingUp("Almost done", 0), last)
        callback { s.resultsHeard("Almost done here") }
        assertEquals(Finished("Almost done here", null), last)
        s.wrapUp()
        assertEquals(1, port.stops, "wrapUp after the end does nothing")
    }

    @Test fun aRecognizerThatNeverAnswersStillEnds() {
        val s = started()
        callback { s.ready() }
        callback { s.partialHeard("Stuck words") }
        s.wrapUp()
        delays.advance(TalkLimits.LAST_WORDS_MS - 1)
        assertTrue(last is WrappingUp)
        delays.advance(1)
        assertEquals(Finished("Stuck words", null), last)
        delays.runDue()
        assertEquals(1, port.closes)
    }

    @Test fun wrapUpBetweenSessions() {
        val s = started()
        callback { s.ready() }
        delays.advance(3_000)
        callback { s.resultsHeard("First part") }
        s.wrapUp()
        assertEquals(Finished("First part", null), last)
        assertEquals(0, port.stops)
        delays.advance(10_000)
        assertEquals(1, port.opened.size, "the waiting reopen was cancelled")
        assertEquals(1, port.closes)
    }

    @Test fun theTimeLimitGivesOverLimit() {
        val s = started()
        callback { s.ready() }
        callback { s.partialHeard("Long talk") }
        delays.advance(TalkLimits.LIMIT_MS - 1)
        assertEquals(0, port.stops)
        delays.advance(1)
        assertEquals(1, port.stops)
        assertEquals(WrappingUp("Long talk", 0), last)
        callback { s.resultsHeard("Long talk") }
        assertEquals(Finished("Long talk", TalkFault.OverLimit), last)
    }

    @Test fun theTimeLimitWithASilentRecognizer() {
        val s = started()
        callback { s.ready() }
        callback { s.partialHeard("Long talk") }
        delays.advance(TalkLimits.LIMIT_MS + TalkLimits.LAST_WORDS_MS)
        assertEquals(Finished("Long talk", TalkFault.OverLimit), last)
    }

    @Test fun anErrorKeepsTheWords() {
        val s = started()
        callback { s.ready() }
        callback { s.segmentHeard("Kept") }
        callback { s.partialHeard("words") }
        callback { s.failed(3) }
        assertEquals(Finished("Kept words", TalkFault.MicTaken), last)
        delays.runDue()
        assertEquals(1, port.closes)
    }

    @Test fun silenceErrorsReopen() {
        val s = started()
        callback { s.ready() }
        callback { s.segmentHeard("Hello") }
        delays.advance(5_000)
        callback { s.failed(7) }
        assertEquals(Capturing("Hello", ""), last)
        delays.runDue()
        assertEquals(2, port.opened.size)
    }

    @Test fun aRefusedSegmentedRequestRetriesAsOneUtteranceAfterAborting() {
        val s = started(sdk = 33)
        callback { s.failed(5) }
        assertEquals(listOf("open", "abort"), port.calls)
        delays.runDue()
        assertEquals(2, port.opened.size)
        assertFalse(segmentedKey in port.opened[1])
        callback { s.ready() }
        callback { s.partialHeard("Works now") }
        assertEquals(Capturing("", "Works now"), last)
    }

    @Test fun aBusyLaterSessionBacksOff() {
        val s = started(sdk = 30)
        callback { s.ready() }
        delays.advance(2_000)
        callback { s.resultsHeard("Hi") }
        delays.runDue()
        callback { s.failed(8) }
        assertEquals(1, port.aborts)
        delays.advance(99)
        assertEquals(2, port.opened.size)
        delays.advance(1)
        assertEquals(3, port.opened.size)
    }

    @Test fun discardAbortsAndTearsDown() {
        val s = started()
        callback { s.ready() }
        callback { s.partialHeard("Never mind") }
        s.discard()
        assertEquals(HearingPhase.Discarded, last)
        assertEquals(1, port.aborts)
        assertEquals(0, port.closes)
        delays.runDue()
        assertEquals(1, port.closes)
        delays.advance(TalkLimits.LIMIT_MS * 2)
        assertEquals(1, port.closes)
        assertEquals(0, port.stops, "the limit was cancelled")
        assertEquals(0, delays.waiting)
    }

    @Test fun closeIsPostedExactlyOnce() {
        val s = started()
        callback { s.ready() }
        s.wrapUp()
        callback { s.resultsHeard("Done") }
        assertEquals(0, port.closes, "never from inside a callback")
        callback { s.failed(5) }
        s.discard()
        s.wrapUp()
        delays.advance(10_000)
        assertEquals(1, port.closes)
        assertEquals(Finished("Done", null), last)
    }

    @Test fun loudness() {
        val s = started()
        assertEquals(0f, s.loudness())
        s.level(4f)
        assertEquals(0.5f, s.loudness())
        s.level(20f)
        assertEquals(1f, s.loudness())
        s.speechEnded()
        assertEquals(0f, s.loudness())
        s.level(-5f)
        assertEquals(0f, s.loudness())
        s.level(10f)
        delays.advance(3_000)
        callback { s.ready() }
        callback { s.resultsHeard("Hi") }
        assertEquals(0f, s.loudness(), "zero as the next session opens")
        delays.runDue()
        s.level(1f)
        assertEquals(0.25f, s.loudness())
    }

    @Test fun lateCallbacksAfterTheEndAreIgnored() {
        val s = started()
        callback { s.ready() }
        callback { s.partialHeard("Bye") }
        s.wrapUp()
        callback { s.resultsHeard("Bye") }
        val count = phases.size
        callback { s.partialHeard("ghost") }
        callback { s.segmentHeard("ghost") }
        callback { s.ready() }
        callback { s.resultsHeard("ghost") }
        callback { s.segmentedSessionEnded() }
        callback { s.failed(3) }
        assertEquals(count, phases.size)
        delays.advance(10_000)
        assertEquals(1, port.opened.size)
    }

    @Test fun noReopenAfterDiscardOrWrapUp() {
        val s = started()
        callback { s.ready() }
        delays.advance(3_000)
        callback { s.resultsHeard("Hi") }
        s.discard()
        delays.advance(10_000)
        assertEquals(1, port.opened.size)

        val port2 = FakePort()
        val t = SpokenSession(port2, delays, { delays.now }, Recognizer.Standard, 33)
        t.begin()
        t.ready()
        t.partialHeard("Hello")
        t.wrapUp()
        t.failed(7) // released: concludes
        delays.advance(10_000)
        assertEquals(1, port2.opened.size)
        assertEquals(1, port2.closes)
    }

    @Test fun watchReplacesAndReportsAtOnce() {
        val s = started()
        val other = mutableListOf<HearingPhase>()
        s.watch { other += it }
        assertEquals(listOf<HearingPhase>(HearingPhase.Warming), other)
        callback { s.ready() }
        assertEquals(2, other.size)
        assertEquals(1, phases.size, "the first watcher was replaced")
        s.watch(null)
        callback { s.partialHeard("x") }
        assertEquals(2, other.size)
    }

    @Test fun theLogLineHasCountsButNeverWords() {
        val s = started()
        callback { s.ready() }
        callback { s.segmentHeard("Secretword one") }
        delays.advance(3_000)
        callback { s.segmentedSessionEnded() }
        delays.runDue()
        callback { s.ready() }
        callback { s.partialHeard("Hiddenphrase") }
        s.wrapUp()
        callback { s.resultsHeard("Hiddenphrase two") }
        val line = logs.single()
        assertFalse(line.contains("ecretword", ignoreCase = true))
        assertFalse(line.contains("iddenphrase", ignoreCase = true))
        assertFalse(Regex("\\b(one|two)\\b", RegexOption.IGNORE_CASE).containsMatchIn(line))
        assertTrue(line.contains("segments=1"))
        assertTrue(line.contains("restarts=1"))
        assertTrue(line.contains("Segmented"))
    }
}
