package io.github.ljmerza.nebrio.data.voice

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What the voice logic itself costs for one partial result, with no screen: BoxVoice over a real SpokenSession and
 * SpeechStitcher, a plain string for the box, a fake recognizer port. Counts what the logic asks of the box (reads,
 * writes, read-alouds) and the time it takes, with an empty box and with a box of 2,000 words, and with a
 * 2,000-word utterance. (Owner, 2026-12-17: words fall behind the talking.) Numbers go to `build/voice-lag/logic.txt`.
 * JVM times: to compare cases with each other, not milliseconds on a phone.
 */
class VoiceLogicCostTest {
    private val delays = FakeDelays()
    private val port = FakePort()

    private class Memory : TalkMemory {
        override var firstTipShown = true
        override var micRequestedBefore = true
    }

    private class Case(val name: String) {
        var box = ""
        var reads = 0
        var writes = 0
        var readAloud = 0
        var charsWritten = 0L
        val micros = ArrayList<Double>()
        lateinit var session: SpokenSession
        lateinit var voice: BoxVoice
    }

    private fun words(n: Int, from: Int = 1) = (from until from + n).joinToString(" ") { "word$it" }

    /** A box that holds [boxWords] words, with the microphone open and the first words heard. */
    private fun open(name: String, boxWords: Int): Case {
        val c = Case(name)
        c.box = words(boxWords)
        val voice = BoxVoice(Memory(), delays, { delays.now })
        voice.boxText = { c.reads++; c.box }
        voice.setBoxText = { c.writes++; c.charsWritten += it.length; c.box = it }
        voice.readAloud = { c.readAloud++ }
        voice.speechAvailable = true
        voice.micAllowed = { true }
        voice.startHearing = {
            SpokenSession(port, delays, { delays.now }, Recognizer.Standard, 33).also { c.session = it; it.begin() }
        }
        c.voice = voice
        // A quick tap on the key opens the microphone with no finger on it.
        voice.input(KeyInput.Touch(atMs = 0, boxHasContent = false, sendAllowed = true, speechAvailable = true, micAllowed = true))
        voice.input(KeyInput.Lift(atMs = 50))
        c.session.ready()
        return c
    }

    /** [n] partial results of [width] words each, growing by one word; times the last [n] of them. */
    private fun feed(c: Case, n: Int, width: Int) {
        for (i in 0 until n) {
            val said = words(width + i)
            val t0 = System.nanoTime()
            c.session.partialHeard(said)
            c.micros += (System.nanoTime() - t0) / 1e3
        }
    }

    private fun stopListening(c: Case) {
        // The panel's Edit: stop listening and keep the words. From here the partials land in the box.
        c.voice.editWhenLanded()
        c.reads = 0; c.writes = 0; c.readAloud = 0; c.charsWritten = 0; c.micros.clear()
    }

    private fun line(c: Case, n: Int) = "%-62s per partial: median %.1f us, mean %.1f us, worst %.1f us | box reads %.2f, box writes %.2f, read-alouds %d, chars written %d".format(
        c.name, c.micros.sorted()[c.micros.size / 2], c.micros.average(), c.micros.max(), c.reads.toDouble() / n, c.writes.toDouble() / n, c.readAloud, c.charsWritten,
    )

    @Test fun whatOnePartialCostsTheLogic() {
        val n = 200
        val out = ArrayList<String>()

        // Warm the JIT with a throwaway run: the first partials of a process aren't what a person hears late.
        repeat(3) { val w = open("warm", 2_000); feed(w, 50, 10); stopListening(w); feed(w, 50, 10) }

        // 1. Still listening (Capturing): the partials go to the panel, the box is untouched.
        val listeningEmpty = open("listening, box empty, partials of 10-60 words", 0)
        feed(listeningEmpty, n, 10)
        out += line(listeningEmpty, n)
        assertEquals(0, listeningEmpty.writes, "the box isn't touched while listening")
        assertEquals(0, listeningEmpty.readAloud)

        // 2. Stopped, words land in the box: empty box, then a 2,000-word box.
        val wrapEmpty = open("stopped, box empty, partials of 10-210 words", 0)
        feed(wrapEmpty, 3, 10)
        stopListening(wrapEmpty)
        feed(wrapEmpty, n, 10)
        out += line(wrapEmpty, n)

        val wrapLong = open("stopped, box 2,000 words, partials of 10-210 words", 2_000)
        feed(wrapLong, 3, 10)
        stopListening(wrapLong)
        feed(wrapLong, n, 10)
        out += line(wrapLong, n)

        // 3. A 2,000-word utterance: partials of 2,000+ words, empty box and long box.
        val bigUtterance = open("stopped, box 2,000 words, partials of 2,000-2,200 words", 2_000)
        feed(bigUtterance, 3, 2_000)
        stopListening(bigUtterance)
        feed(bigUtterance, n, 2_000)
        out += line(bigUtterance, n)

        // The logic's own limits: one read of the box and one write per partial, no read-aloud before the end.
        for (c in listOf(wrapEmpty, wrapLong, bigUtterance)) {
            assertEquals(n, c.writes, "one write per partial (${c.name})")
            assertEquals(n, c.reads, "one read of the box per partial (${c.name})")
            assertEquals(0, c.readAloud, "no read-aloud before the words are final (${c.name})")
        }
        assertTrue(wrapLong.box.endsWith(words(n + 9, 1).substringAfterLast(" ")))

        File("build/voice-lag").apply { mkdirs() }.resolve("logic.txt").writeText(out.joinToString("\n") + "\n")
        println(out.joinToString("\n"))
    }
}
