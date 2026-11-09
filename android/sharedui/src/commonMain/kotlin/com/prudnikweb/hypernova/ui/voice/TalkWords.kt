package com.prudnikweb.hypernova.ui.voice

import com.prudnikweb.hypernova.data.voice.TalkFault
import com.prudnikweb.hypernova.data.voice.TalkNote

/** Every piece of wording the user sees. */
object TalkWords {
    const val SPEAK = "Speak a message"
    const val HEARING_YOU = "Hearing you"
    const val STOP_AND_KEEP = "Stop and keep words"
    const val DISCARD_RECORDING = "Discard recording"
    const val ADD_BY_VOICE = "Add by voice"
    const val MIC_OPEN = "Mic open"
    const val RELEASE_TO_DISCARD = "Release to discard"
    const val GO_AHEAD = "Go ahead…"
    const val DRAG_OFF = "Drag off to discard"
    const val TO_GO = "to go"
    const val DISCARD = "Discard"
    const val SEND_IT = "Send it"
    const val FINISH = "Finish"
    const val FIRST_TIP = "Hold to speak, or tap once to keep the mic open."
    const val MORE_TIP = "Keep holding Send to add more words."
    const val HEARD_NOTHING = "Heard nothing that time."
    const val MIC_WANTED = "Voice typing needs the microphone."
    const val TURN_ON = "Turn on"
    const val MIC_OFF = "The microphone is switched off in system settings."
    const val OPEN_SETTINGS = "Open settings"
    const val NO_RECOGNIZER = "No voice typing on this phone."
    const val OVER_LIMIT = "Stopped at the two-minute limit."
    const val MIC_TAKEN = "The microphone is busy with another app."
    const val MIC_FAILED = "Lost the microphone. Please try again."
    const val IN_THE_BOX = "In the box: "
    const val CLOSE_NOTE = "Close note"

    /** The panel's main button. */
    fun finish(boxSends: Boolean): String = if (boxSends) SEND_IT else FINISH

    /** The timer's tail form, e.g. `0:15 to go`. */
    fun toGo(time: String): String = "$time $TO_GO"

    /** What to read aloud after a listening's words land: give it to [com.prudnikweb.hypernova.data.voice.BoxVoice.readAloud]'s receiver. */
    fun inTheBox(boxText: String): String = IN_THE_BOX + boxText

    fun fault(fault: TalkFault): String = when (fault) {
        TalkFault.NoRecognizer -> NO_RECOGNIZER
        TalkFault.OverLimit -> OVER_LIMIT
        TalkFault.MicTaken -> MIC_TAKEN
        TalkFault.MicFailed -> MIC_FAILED
    }

    fun note(note: TalkNote): String = when (note) {
        is TalkNote.Fault -> fault(note.fault)
        TalkNote.HeardNothing -> HEARD_NOTHING
        TalkNote.FirstTip -> FIRST_TIP
        TalkNote.MoreTip -> MORE_TIP
        is TalkNote.MicNeeded -> if (note.permanentlyOff) MIC_OFF else MIC_WANTED
    }

    /** `m:ss`. */
    fun clock(ms: Long): String {
        val total = (ms.coerceAtLeast(0L)) / 1000
        val m = total / 60
        val s = total % 60
        return "$m:${if (s < 10) "0" else ""}$s"
    }
}
