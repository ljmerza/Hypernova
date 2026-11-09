package com.prudnikweb.hypernova.data.voice

import com.prudnikweb.hypernova.data.voice.ListenStyle
import com.prudnikweb.hypernova.data.voice.Recognizer
import com.prudnikweb.hypernova.data.voice.RecognizerFailure
import kotlin.test.Test
import kotlin.test.assertEquals

class SpeechHelpersTest {
    private val languageModel = "android.speech.extra.LANGUAGE_MODEL"
    private val partial = "android.speech.extra.PARTIAL_RESULTS"
    private val offline = "android.speech.extra.PREFER_OFFLINE"
    private val segmented = "android.speech.extra.SEGMENTED_SESSION"
    private val minimum = "android.speech.extras.SPEECH_INPUT_MINIMUM_LENGTH_MILLIS"
    private val complete = "android.speech.extras.SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS"
    private val possibly = "android.speech.extras.SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS"
    private val formatting = "android.speech.extra.ENABLE_FORMATTING"
    private val mask = "android.speech.extra.MASK_OFFENSIVE_WORDS"

    @Test fun failureOfEachCode() {
        assertEquals(RecognizerFailure.NoMatch, failureOf(7))
        assertEquals(RecognizerFailure.NoSpeech, failureOf(6))
        assertEquals(RecognizerFailure.ClientSide, failureOf(5))
        assertEquals(RecognizerFailure.AudioTrouble, failureOf(3))
        assertEquals(RecognizerFailure.EngineBusy, failureOf(8))
        for (code in listOf(1, 2, 4, 9, 10, 11, 12, 13, 14, 15, 0, -1, 99)) {
            assertEquals(RecognizerFailure.Other, failureOf(code), "code $code")
        }
    }

    @Test fun segmentedExtrasOnApi33Standard() {
        val extras = recognizerExtras(Recognizer.Standard, 33, ListenStyle.Segmented, 120_000L)
        assertEquals(
            mapOf<String, Any>(
                languageModel to "free_form",
                partial to true,
                segmented to minimum,
                minimum to 120_000,
                formatting to "quality",
                mask to false,
            ),
            extras,
        )
        assertEquals(Int::class, extras.getValue(minimum)::class)
    }

    @Test fun segmentedExtrasOnApi34Local() {
        val extras = recognizerExtras(Recognizer.Local, 34, ListenStyle.Segmented, 120_000L)
        assertEquals(
            mapOf<String, Any>(
                languageModel to "free_form",
                partial to true,
                offline to true,
                segmented to minimum,
                minimum to 120_000,
                formatting to "quality",
                mask to false,
            ),
            extras,
        )
    }

    @Test fun oneUtteranceExtrasOnApi33() {
        val extras = recognizerExtras(Recognizer.Standard, 33, ListenStyle.OneUtterance, 120_000L)
        assertEquals(
            mapOf<String, Any>(
                languageModel to "free_form",
                partial to true,
                complete to 4_000L,
                possibly to 4_000L,
                formatting to "quality",
                mask to false,
            ),
            extras,
        )
        assertEquals(Long::class, extras.getValue(complete)::class)
    }

    @Test fun extrasBelowApi33() {
        for (style in ListenStyle.entries) {
            assertEquals(
                mapOf<String, Any>(languageModel to "free_form", partial to true, complete to 4_000L, possibly to 4_000L),
                recognizerExtras(Recognizer.Standard, 30, style, 120_000L),
            )
            assertEquals(
                mapOf<String, Any>(
                    languageModel to "free_form",
                    partial to true,
                    offline to true,
                    complete to 4_000L,
                    possibly to 4_000L,
                ),
                recognizerExtras(Recognizer.Local, 32, style, 120_000L),
            )
        }
    }

    @Test fun firstStyleBySdk() {
        assertEquals(ListenStyle.OneUtterance, firstStyle(23))
        assertEquals(ListenStyle.OneUtterance, firstStyle(32))
        assertEquals(ListenStyle.Segmented, firstStyle(33))
        assertEquals(ListenStyle.Segmented, firstStyle(35))
    }

    @Test fun loudnessMath() {
        assertEquals(0f, loudnessOf(-2f))
        assertEquals(0f, loudnessOf(-10f))
        assertEquals(0.5f, loudnessOf(4f))
        assertEquals(1f, loudnessOf(10f))
        assertEquals(1f, loudnessOf(30f))
        assertEquals(0.25f, loudnessOf(1f))
    }
}
