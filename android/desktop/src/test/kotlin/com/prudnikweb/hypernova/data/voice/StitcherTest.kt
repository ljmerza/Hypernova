package com.prudnikweb.hypernova.data.voice

import com.prudnikweb.hypernova.data.voice.ListenStyle.OneUtterance
import com.prudnikweb.hypernova.data.voice.ListenStyle.Segmented
import com.prudnikweb.hypernova.data.voice.RecognizerFailure.AudioTrouble
import com.prudnikweb.hypernova.data.voice.RecognizerFailure.ClientSide
import com.prudnikweb.hypernova.data.voice.RecognizerFailure.EngineBusy
import com.prudnikweb.hypernova.data.voice.RecognizerFailure.NoMatch
import com.prudnikweb.hypernova.data.voice.RecognizerFailure.NoSpeech
import com.prudnikweb.hypernova.data.voice.RecognizerFailure.Other
import com.prudnikweb.hypernova.data.voice.StitchMove.Conclude
import com.prudnikweb.hypernova.data.voice.StitchMove.Reopen
import com.prudnikweb.hypernova.data.voice.StitchMove.Stay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StitcherTest {
    private fun opened(style: ListenStyle = OneUtterance, at: Long = 0): SpeechStitcher =
        SpeechStitcher(style).also { it.sessionOpened(at) }

    @Test fun oneUtterance() {
        val s = opened()
        assertTrue(s.sessionOpen)
        assertEquals("", s.allText)
        assertEquals(0, s.tentativeStart)
        s.markReady()
        s.partial("Hello")
        assertEquals("Hello", s.tentative)
        assertEquals("", s.firm)
        assertEquals("Hello", s.allText)
        assertEquals(0, s.tentativeStart)
        s.partial(" Hello there ")
        assertEquals("Hello there", s.allText)
        assertEquals(Reopen(0), s.sessionResults("Hello there", 3_000))
        assertEquals("Hello there", s.firm)
        assertEquals("", s.tentative)
        assertEquals(11, s.tentativeStart)
        assertFalse(s.sessionOpen)
        assertEquals(0, s.restartCount)
    }

    @Test fun severalUtterancesAreJoinedAcrossSessions() {
        val s = opened()
        s.partial("Hello there")
        s.sessionResults("Hello there", 2_000)
        s.sessionOpened(2_000)
        assertEquals(1, s.restartCount)
        s.partial("How are")
        assertEquals("how are", s.tentative)
        assertEquals("Hello there how are", s.allText)
        assertEquals(12, s.tentativeStart)
        s.sessionResults("How are you?", 4_000)
        assertEquals("Hello there how are you?", s.firm)
        s.sessionOpened(4_000)
        s.partial("Fine")
        assertEquals("Fine", s.tentative)
        s.sessionResults("Fine thanks!", 6_000)
        s.sessionOpened(6_000)
        s.sessionResults("I think so", 8_000)
        s.sessionOpened(8_000)
        s.sessionResults("NASA agrees…", 10_000)
        s.sessionOpened(10_000)
        s.sessionResults("Then we go", 12_000)
        assertEquals("Hello there how are you? Fine thanks! I think so NASA agrees… Then we go", s.firm)
        assertEquals(5, s.restartCount)
    }

    @Test fun repeatedSettledTextAtTheFrontOfPartialsIsIgnored() {
        val s = opened(Segmented)
        s.markReady()
        s.segment("Hello there")
        assertEquals(1, s.segmentCount)
        assertEquals("Hello there", s.firm)
        s.partial("hello there how are")
        assertEquals("how are", s.tentative)
        assertEquals("Hello there how are", s.allText)
        // Not a whole-word repeat: kept as it is.
        s.partial("Hello therefore")
        assertEquals("hello therefore", s.tentative)
        // Only the repeat: nothing new, the last tentative words stay.
        s.partial("Hello there")
        assertEquals("hello therefore", s.tentative)
    }

    @Test fun finalResultRepeatingEverythingAddsOnlyWhatsNew() {
        val s = opened(Segmented)
        s.segment("One fish")
        s.segment("Two fish")
        assertEquals("One fish two fish", s.firm)
        assertEquals(Stay, s.release())
        assertEquals(Conclude("One fish two fish", null), s.sessionResults("One fish Two fish", 5_000))

        val t = opened(Segmented)
        t.segment("One fish")
        t.segment("Two fish")
        t.sessionResults("two fish", 5_000)
        assertEquals("One fish two fish", t.firm)

        val u = opened(Segmented)
        u.segment("One fish")
        u.partial("Red")
        u.sessionResults("One fish red fish", 5_000)
        assertEquals("One fish red fish", u.firm)
    }

    @Test fun anEmptyFinalResultKeepsTheTentativeWords() {
        val s = opened()
        s.partial("Hello there")
        s.partial("")
        s.partial("   ")
        assertEquals("Hello there", s.tentative)
        assertEquals(Reopen(0), s.sessionResults("", 3_000))
        assertEquals("Hello there", s.firm)
        assertEquals("", s.tentative)
    }

    @Test fun aShorterFinalResultIsTheRecognizersLastWord() {
        val s = opened()
        s.partial("Hello there friend")
        s.sessionResults("Hello there", 3_000)
        assertEquals("Hello there", s.firm)
    }

    @Test fun partialsWithNoOpenSessionAreIgnored() {
        val s = SpeechStitcher(OneUtterance)
        s.partial("Hello")
        assertEquals("", s.allText)
        s.sessionOpened(0)
        s.sessionResults("Hi", 3_000)
        s.partial("Later")
        assertEquals("Hi", s.allText)
        assertEquals(Stay, s.segmentedSessionEnded(4_000))
        assertEquals(Stay, s.failed(Other, 4_000))
    }

    @Test fun segmentedSessionsStaySegmentedWhenSegmentsArrive() {
        val s = opened(Segmented)
        s.markReady()
        s.segment("Hello")
        s.partial("World")
        assertEquals(Reopen(0), s.segmentedSessionEnded(5_000))
        assertEquals("Hello world", s.firm)
        assertEquals(Segmented, s.style)
        s.sessionOpened(5_000)
        s.segment("Again")
        assertEquals(Reopen(0), s.sessionResults("Again", 9_000))
        assertEquals(Segmented, s.style)
        assertEquals("Hello world again", s.firm)
    }

    @Test fun resultsWithNoSegmentFallBackToOneUtterance() {
        val s = opened(Segmented)
        s.markReady()
        s.partial("Hello")
        assertEquals(Reopen(0), s.sessionResults("Hello", 3_000))
        assertEquals(OneUtterance, s.style)
        assertEquals("Hello", s.firm)

        val t = opened(Segmented)
        t.partial("Hello")
        assertEquals(Reopen(0), t.segmentedSessionEnded(3_000))
        assertEquals(OneUtterance, t.style)
        assertEquals("Hello", t.firm)
    }

    @Test fun silenceDoesNotEndAnything() {
        val s = opened()
        s.markReady()
        s.partial("Hello")
        assertEquals(Reopen(0), s.failed(NoMatch, 4_000))
        assertEquals("Hello", s.firm)
        s.sessionOpened(4_000)
        s.markReady()
        assertEquals(Reopen(0), s.failed(NoSpeech, 9_000))
        assertEquals("Hello", s.allText)
    }

    @Test fun quickSilentSessionFallsBackWhenNoSegments() {
        val s = opened(Segmented)
        s.markReady()
        assertEquals(Reopen(100), s.failed(NoSpeech, 300))
        assertEquals(OneUtterance, s.style)

        val t = opened(Segmented)
        t.markReady()
        t.segment("Hi")
        t.sessionResults("Hi", 3_000)
        t.sessionOpened(3_000)
        t.markReady()
        assertEquals(Reopen(100), t.failed(NoMatch, 3_200))
        assertEquals(Segmented, t.style)
    }

    @Test fun aRealFailureEndsWithTheWords() {
        val s = opened()
        s.markReady()
        s.partial("Hello there")
        assertEquals(Conclude("Hello there", TalkFault.MicTaken), s.failed(AudioTrouble, 3_000))

        val t = opened(Segmented)
        t.markReady()
        t.segment("Hello")
        t.partial("there")
        assertEquals(Conclude("Hello there", TalkFault.MicFailed), t.failed(Other, 3_000))

        val u = opened()
        u.partial("Hi")
        assertEquals(Conclude("Hi", null), u.failed(ClientSide, 3_000))
    }

    @Test fun aRefusedSegmentedRequestFallsBackOnceOnly() {
        val s = opened(Segmented)
        assertEquals(Reopen(0, abortFirst = true), s.failed(Other, 50))
        assertEquals(OneUtterance, s.style)
        // The second time it is not retried as segmented: an ordinary failure.
        s.sessionOpened(60)
        assertEquals(Conclude("", TalkFault.MicFailed), s.failed(Other, 80))

        val t = opened(Segmented)
        assertEquals(Reopen(0, abortFirst = true), t.failed(ClientSide, 50))
        t.sessionOpened(60)
        // Still refused: a busy engine retry with back-off, never a second fallback.
        assertEquals(Reopen(100, abortFirst = true), t.failed(ClientSide, 80))
        assertEquals(OneUtterance, t.style)
    }

    @Test fun aSegmentedRequestThatBecameReadyIsNotBlamed() {
        val s = opened(Segmented)
        s.markReady()
        s.partial("Hello")
        assertEquals(Conclude("Hello", TalkFault.MicTaken), s.failed(EngineBusy, 2_000))
    }

    @Test fun aRefusedLaterSessionIsRetriedWithAbortFirst() {
        val s = opened()
        s.markReady()
        s.sessionResults("Hello", 3_000)
        s.sessionOpened(3_000)
        s.partial("there")
        assertEquals(Reopen(100, abortFirst = true), s.failed(EngineBusy, 3_050))
        assertEquals("Hello there", s.firm)
        s.sessionOpened(3_200)
        assertEquals(Reopen(200, abortFirst = true), s.failed(AudioTrouble, 3_250))
        s.sessionOpened(3_500)
        assertEquals(Reopen(400, abortFirst = true), s.failed(ClientSide, 3_550))
        s.sessionOpened(4_000)
        assertEquals(Reopen(800, abortFirst = true), s.failed(ClientSide, 4_050))
        s.sessionOpened(5_000)
        assertEquals(Conclude("Hello there", TalkFault.MicFailed), s.failed(ClientSide, 5_050))

        val t = opened()
        t.sessionResults("Hello", 3_000)
        for (i in 0 until 4) {
            t.sessionOpened(3_000L + i * 100)
            t.failed(EngineBusy, 3_010L + i * 100)
        }
        t.sessionOpened(4_000)
        assertEquals(Conclude("Hello", TalkFault.MicTaken), t.failed(AudioTrouble, 4_010))
    }

    @Test fun aLaterSessionThatWasReadyFailsForReal() {
        val s = opened()
        s.sessionResults("Hello", 3_000)
        s.sessionOpened(3_000)
        s.markReady()
        assertEquals(Conclude("Hello", TalkFault.MicTaken), s.failed(EngineBusy, 3_050))
    }

    @Test fun quickSessionsAreBoundedWithBackoff() {
        val s = opened()
        s.markReady()
        assertEquals(Reopen(100), s.sessionResults("", 200))
        s.sessionOpened(300)
        assertEquals(Reopen(200), s.failed(NoSpeech, 500))
        s.sessionOpened(700)
        assertEquals(Reopen(400), s.failed(NoMatch, 800))
        s.sessionOpened(1_200)
        assertEquals(Reopen(800), s.sessionResults("  ", 1_300))
        s.sessionOpened(2_100)
        assertEquals(Conclude("", TalkFault.MicFailed), s.failed(NoMatch, 2_200))
    }

    @Test fun quickCountResetsAfterHearingSomething() {
        val s = opened()
        assertEquals(Reopen(100), s.sessionResults("", 200))
        s.sessionOpened(300)
        assertEquals(Reopen(200), s.sessionResults("", 400))
        s.sessionOpened(500)
        s.partial("Yes")
        assertEquals(Reopen(0), s.sessionResults("", 600))
        assertEquals("Yes", s.firm)
        s.sessionOpened(700)
        assertEquals(Reopen(100), s.sessionResults("", 800))
        // A long silent session resets it too.
        s.sessionOpened(900)
        assertEquals(Reopen(0), s.failed(NoSpeech, 5_000))
    }

    @Test fun releaseDuringASession() {
        val s = opened()
        s.partial("Hello")
        assertEquals(Stay, s.release())
        assertTrue(s.released)
        assertTrue(s.sessionOpen)
        s.partial("Hello there")
        assertEquals(Conclude("Hello there", null), s.sessionResults("Hello there", 2_000))

        val t = opened(Segmented)
        t.segment("Hello")
        t.partial("there")
        t.release()
        assertEquals(Conclude("Hello there", null), t.segmentedSessionEnded(2_000))
    }

    @Test fun releaseBetweenSessions() {
        val s = opened()
        s.sessionResults("Hello", 2_000)
        assertEquals(Conclude("Hello", null), s.release())
        assertTrue(s.released)
    }

    @Test fun aFailureAfterRelease() {
        val s = opened()
        s.partial("Hello")
        s.release()
        assertEquals(Conclude("Hello", TalkFault.MicTaken), s.failed(AudioTrouble, 2_000))

        val t = opened()
        t.partial("Hello")
        t.release()
        assertEquals(Conclude("Hello", null), t.failed(NoMatch, 2_000))
    }

    @Test fun faultForEveryFailure() {
        assertNull(faultFor(NoMatch))
        assertNull(faultFor(NoSpeech))
        assertNull(faultFor(ClientSide))
        assertEquals(TalkFault.MicTaken, faultFor(AudioTrouble))
        assertEquals(TalkFault.MicTaken, faultFor(EngineBusy))
        assertEquals(TalkFault.MicFailed, faultFor(Other))
    }

    @Test fun joinedUtteranceEveryBranch() {
        // Either side empty: the trimmed words, unchanged.
        assertEquals("Hello", joinedUtterance("", " Hello "))
        assertEquals("Hello", joinedUtterance("   ", "Hello"))
        assertEquals("", joinedUtterance("Before", "   "))
        // After a sentence end: upper-cased.
        assertEquals("Then", joinedUtterance("Done.", "then"))
        assertEquals("Then", joinedUtterance("Done?  ", "then"))
        assertEquals("Then", joinedUtterance("Done!", "Then"))
        assertEquals("Then", joinedUtterance("Done…", "then"))
        assertEquals("I think", joinedUtterance("Done.", "I think"))
        // Otherwise unchanged when lower-case already...
        assertEquals("and more", joinedUtterance("Hello", "and more"))
        assertEquals("3 apples", joinedUtterance("Hello", "3 apples"))
        // ...when it's "I"...
        assertEquals("I", joinedUtterance("Hello", "I"))
        assertEquals("I think", joinedUtterance("Hello", "I think"))
        assertEquals("I'm here", joinedUtterance("Hello", "I'm here"))
        assertEquals("I’m here", joinedUtterance("Hello", "I’m here"))
        assertEquals("it", joinedUtterance("Hello", "It"))
        assertEquals("ice", joinedUtterance("Hello", "Ice"))
        // ...or an acronym.
        assertEquals("NASA said", joinedUtterance("Hello", "NASA said"))
        assertEquals("OK", joinedUtterance("Hello", "OK"))
        // Otherwise lower-cased.
        assertEquals("how are you", joinedUtterance("Hello", "How are you"))
        assertEquals("a", joinedUtterance("Hello,", "A"))
    }
}
