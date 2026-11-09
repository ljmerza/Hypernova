package com.prudnikweb.hypernova.data.voice

sealed interface KeyPhase {
    data object Resting : KeyPhase
    data class Pressing(val pressedAtMs: Long, val adding: Boolean) : KeyPhase
    data class AboutToDrop(val pressedAtMs: Long, val adding: Boolean) : KeyPhase
    data object OpenMic : KeyPhase
    data class SendDown(
        val pressedAtMs: Long,
        val sendAllowed: Boolean,
        val voiceOk: Boolean,
        val micAllowed: Boolean,
    ) : KeyPhase
}

sealed interface KeyInput {
    data class Touch(
        val atMs: Long,
        val boxHasContent: Boolean,
        val sendAllowed: Boolean,
        val speechAvailable: Boolean,
        val micAllowed: Boolean,
    ) : KeyInput
    data class Slide(val distanceDp: Float) : KeyInput
    data class Lift(val atMs: Long) : KeyInput
    data object TouchTaken : KeyInput
    data class SendHoldElapsed(val atMs: Long) : KeyInput
    data object End : KeyInput
    data object EndAndSend : KeyInput
    data object Drop : KeyInput
    data class ReaderStart(val adding: Boolean, val micAllowed: Boolean) : KeyInput
    data object ListeningOver : KeyInput
}

enum class Feel { Began, NearDrop, Kept, Dropped }

sealed interface KeyAction {
    data object RequestMic : KeyAction
    data class BeginListening(val adding: Boolean) : KeyAction
    data object EndListening : KeyAction
    data object DropListening : KeyAction
    data object SendTheBox : KeyAction
    data class Feedback(val feel: Feel) : KeyAction
}

data class KeyStep(val phase: KeyPhase, val actions: List<KeyAction> = emptyList())

private val kept = listOf(KeyAction.EndListening, KeyAction.Feedback(Feel.Kept))
private val dropped = listOf(KeyAction.DropListening, KeyAction.Feedback(Feel.Dropped))

private fun began(adding: Boolean) = listOf(KeyAction.BeginListening(adding), KeyAction.Feedback(Feel.Began))

/** The key's gesture as a pure reducer: section 3 of the specification, transition by transition. */
fun nextKeyStep(phase: KeyPhase, input: KeyInput): KeyStep {
    val same = KeyStep(phase)
    return when (input) {
        is KeyInput.Touch -> when (phase) {
            KeyPhase.OpenMic -> KeyStep(KeyPhase.Resting, kept)
            KeyPhase.Resting -> when {
                input.boxHasContent -> KeyStep(
                    KeyPhase.SendDown(input.atMs, input.sendAllowed, input.speechAvailable, input.micAllowed),
                )
                !input.speechAvailable -> same
                !input.micAllowed -> KeyStep(phase, listOf(KeyAction.RequestMic))
                else -> KeyStep(KeyPhase.Pressing(input.atMs, adding = false), began(false))
            }
            else -> same
        }
        is KeyInput.Slide -> when (phase) {
            is KeyPhase.Pressing ->
                if (input.distanceDp > TalkLimits.DROP_DISTANCE_DP) {
                    KeyStep(KeyPhase.AboutToDrop(phase.pressedAtMs, phase.adding), listOf(KeyAction.Feedback(Feel.NearDrop)))
                } else same
            is KeyPhase.AboutToDrop ->
                if (input.distanceDp < TalkLimits.UNDROP_DISTANCE_DP) {
                    KeyStep(KeyPhase.Pressing(phase.pressedAtMs, phase.adding))
                } else same
            else -> same
        }
        is KeyInput.Lift -> when (phase) {
            is KeyPhase.Pressing ->
                if (phase.adding || input.atMs - phase.pressedAtMs >= TalkLimits.HOLD_THRESHOLD_MS) {
                    KeyStep(KeyPhase.Resting, kept)
                } else KeyStep(KeyPhase.OpenMic)
            is KeyPhase.AboutToDrop -> KeyStep(KeyPhase.Resting, dropped)
            is KeyPhase.SendDown ->
                KeyStep(KeyPhase.Resting, if (phase.sendAllowed) listOf(KeyAction.SendTheBox) else emptyList())
            else -> same
        }
        KeyInput.TouchTaken -> when (phase) {
            is KeyPhase.Pressing, is KeyPhase.AboutToDrop -> KeyStep(KeyPhase.Resting, kept)
            is KeyPhase.SendDown -> KeyStep(KeyPhase.Resting)
            else -> same
        }
        is KeyInput.SendHoldElapsed -> when {
            phase !is KeyPhase.SendDown || !phase.voiceOk -> same
            !phase.micAllowed -> KeyStep(KeyPhase.Resting, listOf(KeyAction.RequestMic))
            else -> KeyStep(KeyPhase.Pressing(input.atMs, adding = true), began(true))
        }
        KeyInput.End ->
            if (phase == KeyPhase.OpenMic) KeyStep(KeyPhase.Resting, kept) else same
        KeyInput.EndAndSend ->
            if (phase == KeyPhase.OpenMic) {
                KeyStep(
                    KeyPhase.Resting,
                    listOf(KeyAction.EndListening, KeyAction.SendTheBox, KeyAction.Feedback(Feel.Kept)),
                )
            } else same
        KeyInput.Drop -> when (phase) {
            KeyPhase.OpenMic, is KeyPhase.Pressing, is KeyPhase.AboutToDrop -> KeyStep(KeyPhase.Resting, dropped)
            else -> same
        }
        is KeyInput.ReaderStart -> when {
            phase != KeyPhase.Resting -> same
            !input.micAllowed -> KeyStep(phase, listOf(KeyAction.RequestMic))
            else -> KeyStep(KeyPhase.OpenMic, began(input.adding))
        }
        KeyInput.ListeningOver -> KeyStep(KeyPhase.Resting)
    }
}
