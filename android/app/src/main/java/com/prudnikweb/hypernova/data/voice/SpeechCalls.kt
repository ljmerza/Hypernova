package com.prudnikweb.hypernova.data.voice

import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.prudnikweb.hypernova.data.voice.ListenStyle
import com.prudnikweb.hypernova.data.voice.Recognizer
import com.prudnikweb.hypernova.data.voice.RecognizerFailure

// Everything in this file uses only compile-time constants from android.*, which the compiler
// inlines, so it runs without Android present.

/** The recognizer, as the logic sees it. Real: over SpeechRecognizer. In tests: a fake. */
interface SpeechPort {
    fun open(extras: Map<String, Any>)
    fun stop()
    fun abort()
    fun close()
}

private const val API_SEGMENTED = 33 // TIRAMISU
private const val SILENCE_MS = 4_000L

fun failureOf(code: Int): RecognizerFailure = when (code) {
    SpeechRecognizer.ERROR_NO_MATCH -> RecognizerFailure.NoMatch
    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> RecognizerFailure.NoSpeech
    SpeechRecognizer.ERROR_CLIENT -> RecognizerFailure.ClientSide
    SpeechRecognizer.ERROR_AUDIO -> RecognizerFailure.AudioTrouble
    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> RecognizerFailure.EngineBusy
    else -> RecognizerFailure.Other
}

fun recognizerExtras(engine: Recognizer, sdk: Int, style: ListenStyle, limitMs: Long): Map<String, Any> {
    val extras = LinkedHashMap<String, Any>()
    extras[RecognizerIntent.EXTRA_LANGUAGE_MODEL] = RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
    extras[RecognizerIntent.EXTRA_PARTIAL_RESULTS] = true
    if (engine == Recognizer.Local) extras[RecognizerIntent.EXTRA_PREFER_OFFLINE] = true
    if (sdk >= API_SEGMENTED && style == ListenStyle.Segmented) {
        extras[RecognizerIntent.EXTRA_SEGMENTED_SESSION] = RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS
        extras[RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS] =
            limitMs.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    } else {
        extras[RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS] = SILENCE_MS
        extras[RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS] = SILENCE_MS
    }
    if (sdk >= API_SEGMENTED) {
        extras[RecognizerIntent.EXTRA_ENABLE_FORMATTING] = RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY
        extras[RecognizerIntent.EXTRA_MASK_OFFENSIVE_WORDS] = false
    }
    return extras
}

fun firstStyle(sdk: Int): ListenStyle = if (sdk >= API_SEGMENTED) ListenStyle.Segmented else ListenStyle.OneUtterance

fun loudnessOf(rmsDb: Float): Float = ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)
