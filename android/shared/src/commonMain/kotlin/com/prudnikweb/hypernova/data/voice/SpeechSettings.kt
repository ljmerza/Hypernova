package com.prudnikweb.hypernova.data.voice

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.prudnikweb.hypernova.data.Prefs
import com.prudnikweb.hypernova.data.Storage

/**
 * What voice typing keeps on this device: which recognizer Settings chose, and what it has already
 * said once. Its file and keys are the ones the app has always used, so a saved choice stays.
 */
class SpeechSettings private constructor(private val prefs: Prefs) : TalkMemory {
    var choice by mutableStateOf(choiceOf(prefs.getString("dictationEngine", null)))
        private set

    fun choose(c: SpeechChoice) {
        choice = c
        prefs.edit().putString("dictationEngine", keyOf(c)).apply()
    }

    /** The owner's own server reads the words; [choice] is then what listens when it can't. */
    var viaServer by mutableStateOf(prefs.getBoolean("viaServer", false))
        private set

    fun chooseServer(on: Boolean) {
        viaServer = on
        prefs.edit().putBoolean("viaServer", on).apply()
    }

    override var firstTipShown: Boolean
        get() = prefs.getBoolean("firstHintShown", false)
        set(v) = prefs.edit().putBoolean("firstHintShown", v).apply()
    override var micRequestedBefore: Boolean
        get() = prefs.getBoolean("micAsked", false)
        set(v) = prefs.edit().putBoolean("micAsked", v).apply()

    companion object {
        private fun keyOf(c: SpeechChoice) = if (c == SpeechChoice.LocalOnly) "onDevice" else "phone"
        private fun choiceOf(key: String?) = if (key == "onDevice") SpeechChoice.LocalOnly else SpeechChoice.Standard

        @Volatile private var one: SpeechSettings? = null
        fun of(storage: Storage): SpeechSettings = one ?: synchronized(this) {
            one ?: SpeechSettings(storage.prefs("voice")).also { one = it }
        }
    }
}
