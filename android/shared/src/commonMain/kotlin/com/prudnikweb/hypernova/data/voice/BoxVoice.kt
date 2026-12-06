package com.prudnikweb.hypernova.data.voice

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class SpeechChoice { Standard, LocalOnly }
enum class Recognizer { Standard, Local }

fun pickRecognizer(choice: SpeechChoice, hasStandard: Boolean, hasOnDevice: Boolean): Recognizer? = when (choice) {
    SpeechChoice.Standard -> when {
        hasStandard -> Recognizer.Standard
        hasOnDevice -> Recognizer.Local
        else -> null
    }
    SpeechChoice.LocalOnly -> if (hasOnDevice) Recognizer.Local else null
}

sealed interface HearingPhase {
    data object Warming : HearingPhase
    data class Capturing(val firm: String, val tentative: String) : HearingPhase
    data class WrappingUp(val allText: String, val tentativeStart: Int) : HearingPhase
    data class Finished(val allText: String, val fault: TalkFault? = null) : HearingPhase
    data object Discarded : HearingPhase
}

interface Hearing {
    val startedAtMs: Long
    fun watch(watcher: ((HearingPhase) -> Unit)?)
    fun loudness(): Float
    fun wrapUp()
    fun discard()
}

fun interface TimerHandle { fun cancel() }
fun interface Delays { fun after(ms: Long, block: () -> Unit): TimerHandle }

interface TalkMemory {
    var firstTipShown: Boolean
    var micRequestedBefore: Boolean
}

sealed interface TalkNote {
    val showMs: Long

    data class Fault(val fault: TalkFault) : TalkNote {
        override val showMs: Long get() = 4_000L
    }
    data object HeardNothing : TalkNote {
        override val showMs: Long get() = 2_500L
    }
    data object FirstTip : TalkNote {
        override val showMs: Long get() = 6_000L
    }
    data class MicNeeded(val permanentlyOff: Boolean) : TalkNote {
        override val showMs: Long get() = 8_000L
    }
}

/**
 * The voice side of one message box: the key's gesture, the hearing being followed,
 * and how its words land in the box. All state the drawing reads is Compose state.
 */
@Stable
class BoxVoice(
    private val memory: TalkMemory,
    private val delays: Delays,
    val nowMs: () -> Long,
) {
    var boxText: () -> String = { "" }
    var setBoxText: (String) -> Unit = {}
    var sendBox: () -> Unit = {}
    var boxSends: Boolean by mutableStateOf(true)
    var requestMic: () -> Unit = {}
    var micAllowed: () -> Boolean = { false }
    var speechAvailable: Boolean by mutableStateOf(false)
    var startHearing: () -> Hearing? = { null }
    var haptic: (Feel) -> Unit = {}
    var readAloud: (String) -> Unit = {}
    /** Hands the box to the person to edit (the host opens the keyboard here). Called once after `Edit`. */
    var editBox: () -> Unit = {}

    var keyPhase: KeyPhase by mutableStateOf(KeyPhase.Resting)
        private set
    var hearing: Hearing? by mutableStateOf(null)
        private set
    var hearingPhase: HearingPhase? by mutableStateOf(null)
        private set
    var discarded: Boolean by mutableStateOf(false)
        private set
    var note: TalkNote? by mutableStateOf(null)
        private set
    var dimRange: IntRange? by mutableStateOf(null)
        private set

    val micOpen: Boolean
        get() = keyPhase.let { it is KeyPhase.Pressing || it is KeyPhase.AboutToDrop || it == KeyPhase.OpenMic }
    val aboutToDrop: Boolean get() = keyPhase is KeyPhase.AboutToDrop
    val openMic: Boolean get() = keyPhase == KeyPhase.OpenMic
    val fingerDown: Boolean get() = micOpen && !openMic
    val quietWrapUp: Boolean
        get() {
            if (hearing == null || micOpen) return false
            val p = hearingPhase
            return p is HearingPhase.WrappingUp && p.allText.isEmpty()
        }

    /**
     * Listening has ended, but the hearing is still followed: its last words haven't all
     * landed in the box yet, or it isn't yet clear there are none. The key must not act as
     * a microphone now; a tap sends once the words are in ([sendOnceLanded]).
     */
    val wordsLanding: Boolean get() = hearing != null && !micOpen

    // What the box held the first time words were put in, and what we last put there.
    private var base: String? = null
    private var lastPut: String? = null

    private var noteTimer: TimerHandle? = null
    private var noteGeneration = 0

    private val waiters = mutableListOf<Waiter>()

    // The one send remembered from taps on the key while words are landing.
    private var landedSend: Waiter? = null
    private var landedSendNeedsWords = true

    // The one hand-over to editing that `Edit` asked for, waiting for the words to land.
    private var pendingEdit: Waiter? = null

    private inner class Waiter(val then: () -> Unit) {
        var done = false
        var timer: TimerHandle? = null
        fun run() {
            if (done) return
            done = true
            timer?.cancel()
            waiters.remove(this)
            then()
        }
        fun cancel() {
            done = true
            timer?.cancel()
            waiters.remove(this)
        }
    }

    fun input(input: KeyInput) {
        val step = nextKeyStep(keyPhase, input)
        keyPhase = step.phase
        for (action in step.actions) {
            when (action) {
                KeyAction.RequestMic -> requestMic()
                is KeyAction.BeginListening -> begin()
                KeyAction.EndListening -> hearing?.wrapUp()
                KeyAction.DropListening -> {
                    discarded = true
                    hearing?.discard()
                }
                KeyAction.SendTheBox -> sendWhenReady()
                is KeyAction.Feedback -> haptic(action.feel)
            }
        }
    }

    fun sendWhenReady() {
        if (hearing == null || micOpen) sendBox() else whenHeard { sendBox() }
    }

    /**
     * A tap on the key while [wordsLanding]: send the box once the words have landed (or after
     * [TalkLimits.BOX_WAIT_MS]), once only however many taps there were. With [needsWords] (the
     * box was empty when tapped), nothing is sent if the box is still empty by then.
     */
    fun sendOnceLanded(needsWords: Boolean) {
        if (hearing == null || micOpen) {
            if (!needsWords || boxText().isNotBlank()) sendBox()
            return
        }
        if (landedSend != null) {
            landedSendNeedsWords = landedSendNeedsWords && needsWords
            return
        }
        landedSendNeedsWords = needsWords
        landedSend = whenHeard {
            landedSend = null
            if (!landedSendNeedsWords || boxText().isNotBlank()) sendBox()
        }
    }

    /**
     * The panel's `Edit`: stop listening and keep the words, exactly as stopping does, then once
     * they've landed (or after [TalkLimits.BOX_WAIT_MS]) hand the box over with [editBox], once.
     * Works from any phase in which the microphone is open. Never sends, never touches the keyboard.
     * If the box leaves the screen first ([boxGone]), [editBox] isn't called.
     */
    fun editWhenLanded() {
        if (!micOpen) return
        if (openMic) input(KeyInput.End) else appLeft()
        pendingEdit?.cancel()
        pendingEdit = null
        if (hearing == null) {
            editBox()
        } else {
            pendingEdit = whenHeard {
                pendingEdit = null
                editBox()
            }
        }
    }

    /**
     * The panel's `Send it`: stop listening and send the box once the last words have landed.
     * Works from any phase in which the microphone is open.
     */
    fun endAndSend() {
        if (!micOpen) return
        if (openMic) {
            input(KeyInput.EndAndSend)
        } else {
            appLeft()
            sendWhenReady()
        }
    }

    /**
     * Stop listening and keep the words, whichever way the microphone is open (Change 8), then
     * call [then] once: at once if no hearing is followed, otherwise when it ends or after
     * [TalkLimits.BOX_WAIT_MS]. Never sends, never touches the keyboard.
     */
    fun finishThen(then: () -> Unit) {
        if (openMic) input(KeyInput.End) else if (fingerDown) appLeft()
        if (hearing == null) then() else whenHeard(then)
    }

    fun firstAppearance() {
        if (!memory.firstTipShown && note == null) {
            memory.firstTipShown = true
            showNote(TalkNote.FirstTip)
        }
    }

    fun showNote(note: TalkNote) {
        noteTimer?.cancel()
        val generation = ++noteGeneration
        this.note = note
        noteTimer = delays.after(note.showMs) {
            if (noteGeneration == generation) {
                this.note = null
                noteTimer = null
            }
        }
    }

    fun dismissNote() {
        noteTimer?.cancel()
        noteTimer = null
        noteGeneration++
        note = null
    }

    fun appLeft() {
        if (micOpen) {
            keyPhase = KeyPhase.Resting
            hearing?.wrapUp()
        }
    }

    fun boxGone() {
        pendingEdit?.cancel()
        pendingEdit = null
        if (micOpen) {
            keyPhase = KeyPhase.Resting
            discarded = true
            hearing?.discard()
        }
        stopFollowing()
        noteTimer?.cancel()
        noteTimer = null
    }

    private fun begin() {
        stopFollowing()
        discarded = false
        dismissNote()
        val h = startHearing()
        if (h == null) {
            keyPhase = KeyPhase.Resting
            showNote(TalkNote.Fault(TalkFault.NoRecognizer))
            return
        }
        hearing = h
        h.watch { phase -> heard(h, phase) }
    }

    private fun heard(from: Hearing, phase: HearingPhase) {
        if (hearing !== from) return
        hearingPhase = phase
        when (phase) {
            HearingPhase.Warming, is HearingPhase.Capturing -> Unit
            is HearingPhase.WrappingUp -> placeWhileWrapping(phase)
            is HearingPhase.Finished -> {
                placeFinal(phase)
                stopFollowing()
                if (micOpen) input(KeyInput.ListeningOver)
            }
            HearingPhase.Discarded -> {
                stopFollowing()
                if (micOpen) input(KeyInput.ListeningOver)
            }
        }
    }

    private fun placeWhileWrapping(phase: HearingPhase.WrappingUp) {
        if (phase.allText.isEmpty()) return
        val box = boxText()
        val last = lastPut
        if (last != null && box != last) {
            dimRange = null
            return
        }
        val b = base ?: box.also { base = it }
        val lead = if (b.isEmpty() || b.last().isWhitespace()) b else "$b "
        val wanted = lead + phase.allText
        if (wanted != box) setBoxText(wanted)
        lastPut = wanted
        dimRange = if (phase.tentativeStart >= phase.allText.length) {
            null
        } else {
            (lead.length + phase.tentativeStart) until wanted.length
        }
    }

    private fun placeFinal(phase: HearingPhase.Finished) {
        val box = boxText()
        val b = base ?: box
        val text = phase.allText
        val final = when {
            b.isEmpty() || text.isEmpty() -> b + text
            b.last().isWhitespace() -> b + text
            else -> "$b $text"
        }
        val last = lastPut
        if (text.isNotEmpty() && (last == null || box == last) && final != box) setBoxText(final)
        when {
            phase.fault != null -> showNote(TalkNote.Fault(phase.fault))
            text.isEmpty() -> showNote(TalkNote.HeardNothing)
        }
        if (text.isNotEmpty()) readAloud(boxText())
    }

    private fun stopFollowing() {
        val h = hearing
        hearing = null
        base = null
        lastPut = null
        dimRange = null
        h?.watch(null)
        if (waiters.isNotEmpty()) waiters.toList().forEach { it.run() }
    }

    private fun whenHeard(then: () -> Unit): Waiter {
        val waiter = Waiter(then)
        waiters += waiter
        waiter.timer = delays.after(TalkLimits.BOX_WAIT_MS) { waiter.run() }
        return waiter
    }
}
