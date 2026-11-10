package com.prudnikweb.hypernova.ui.voice

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.voice.BoxVoice
import com.prudnikweb.hypernova.data.voice.KeyInput
import com.prudnikweb.hypernova.data.voice.KeyPhase
import com.prudnikweb.hypernova.data.voice.TalkLimits

private enum class KeyFace { OpenMic, Holding, Uploading, Send, QuietWrapUp, Landing, Mic, Idle }

@Composable
fun TalkKey(
    voice: BoxVoice,
    showsSend: Boolean,
    sendAllowed: Boolean,
    sendLabel: String,
    look: TalkLook,
    parts: TalkParts,
    modifier: Modifier = Modifier,
    uploading: Boolean = false,
    onLongSend: (() -> Unit)? = null,
    longSendLabel: String? = null,
) {
    val micOpen = voice.micOpen
    val face = when {
        voice.openMic -> KeyFace.OpenMic
        micOpen -> KeyFace.Holding
        showsSend && uploading -> KeyFace.Uploading
        showsSend -> KeyFace.Send
        voice.quietWrapUp -> KeyFace.QuietWrapUp
        voice.wordsLanding -> KeyFace.Landing // words still to land: a tap sends, never a mic
        voice.speechAvailable -> KeyFace.Mic
        else -> KeyFace.Idle
    }
    val tone = if (voice.aboutToDrop) look.danger else look.accent
    val grow = face == KeyFace.Holding && !look.reducedMotion
    val scale by animateFloatAsState(
        targetValue = if (grow) 1.12f else 1f,
        animationSpec = tween(durationMillis = 280, easing = ExpoOut),
        label = "keyScale",
    )
    val frame = rememberDrawClock(micOpen && !look.reducedMotion)

    val currentShowsSend by rememberUpdatedState(showsSend)
    val currentSendAllowed by rememberUpdatedState(sendAllowed)
    val currentLongSend by rememberUpdatedState(onLongSend)

    val boxSends = voice.boxSends
    val keyboard = LocalSoftwareKeyboardController.current

    val label = if ((showsSend || voice.wordsLanding) && !micOpen) sendLabel else TalkWords.SPEAK

    Box(
        modifier = modifier
            .size(48.dp)
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = label
                if (micOpen) stateDescription = TalkWords.HEARING_YOU
                onClick {
                    when {
                        voice.micOpen -> voice.input(KeyInput.End)
                        voice.wordsLanding ->
                            if (!currentShowsSend || currentSendAllowed) voice.sendOnceLanded(needsWords = !currentShowsSend)
                        currentShowsSend -> if (currentSendAllowed) voice.sendWhenReady()
                        else -> voice.input(KeyInput.ReaderStart(adding = false, micAllowed = voice.micAllowed()))
                    }
                    true
                }
                val actions = mutableListOf<CustomAccessibilityAction>()
                if (micOpen) {
                    // The panel is hidden from a screen reader, so these mirror its buttons.
                    actions += CustomAccessibilityAction(TalkWords.DISCARD_RECORDING) { voice.input(KeyInput.Drop); true }
                    actions += CustomAccessibilityAction(TalkWords.EDIT) { voice.editWhenLanded(); true }
                    if (boxSends) {
                        actions += CustomAccessibilityAction(TalkWords.SEND_IT) {
                            keyboard?.hide()
                            voice.endAndSend()
                            true
                        }
                    }
                } else {
                    if (showsSend && voice.speechAvailable) {
                        actions += CustomAccessibilityAction(TalkWords.ADD_BY_VOICE) {
                            voice.input(KeyInput.ReaderStart(adding = true, micAllowed = voice.micAllowed()))
                            true
                        }
                    }
                    if (onLongSend != null) {
                        actions += CustomAccessibilityAction(longSendLabel ?: "") { onLongSend(); true }
                    }
                }
                if (actions.isNotEmpty()) customActions = actions
            }
            .pointerInput(voice) {
                coroutineScope {
                    val gestures = this
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        // Listening has ended but its words haven't landed: this press can only
                        // be a tap on Send. It's held as a SendDown that neither sends by itself
                        // nor offers anything on a hold; the lift sends once the words are in.
                        val landing = voice.wordsLanding
                        val landingSends = landing && (!currentShowsSend || currentSendAllowed)
                        val needsWords = !currentShowsSend
                        voice.input(
                            KeyInput.Touch(
                                atMs = voice.nowMs(),
                                boxHasContent = landing || currentShowsSend,
                                sendAllowed = !landing && currentSendAllowed,
                                speechAvailable = !landing && voice.speechAvailable,
                                micAllowed = voice.micAllowed(),
                            ),
                        )
                        down.consume()
                        val phase = voice.keyPhase
                        val longSend = currentLongSend
                        var hold: Job? = null
                        if (phase is KeyPhase.SendDown && !landing) {
                            if (longSend != null) {
                                hold = gestures.launch {
                                    delay(TalkLimits.SEND_HOLD_MS)
                                    if (voice.keyPhase is KeyPhase.SendDown) {
                                        voice.input(KeyInput.TouchTaken)
                                        longSend()
                                    }
                                }
                            } else if (phase.voiceOk) {
                                hold = gestures.launch {
                                    delay(TalkLimits.SEND_HOLD_MS)
                                    voice.input(KeyInput.SendHoldElapsed(voice.nowMs()))
                                }
                            }
                        }
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: continue
                                if (!change.pressed) {
                                    if (change.isConsumed) {
                                        voice.input(KeyInput.TouchTaken)
                                    } else {
                                        voice.input(KeyInput.Lift(voice.nowMs()))
                                        if (landingSends && phase is KeyPhase.SendDown) {
                                            voice.sendOnceLanded(needsWords)
                                        }
                                    }
                                    break
                                }
                                val distance = (change.position - down.position).getDistance().toDp().value
                                voice.input(KeyInput.Slide(distance))
                                change.consume()
                            }
                        } catch (e: CancellationException) {
                            voice.input(KeyInput.TouchTaken)
                            throw e
                        } finally {
                            hold?.cancel()
                        }
                    }
                }
            }
            .drawBehind {
                if (!micOpen) return@drawBehind
                val edge = 22.dp.toPx() * scale
                if (look.reducedMotion) {
                    drawCircle(tone.copy(alpha = 0.3f), radius = edge + 4.dp.toPx(), style = Stroke(1.dp.toPx()))
                } else {
                    frame.longValue // redraw on every frame while listening
                    val loud = (voice.hearing?.loudness() ?: 0f).coerceIn(0f, 1f)
                    drawCircle(
                        tone.copy(alpha = 0.10f + 0.20f * loud),
                        radius = edge + 2.dp.toPx() + 7.dp.toPx() * loud,
                    )
                    drawCircle(
                        tone.copy(alpha = 0.30f + 0.45f * loud),
                        radius = edge + 1.dp.toPx() + 5.dp.toPx() * loud,
                        style = Stroke(1.dp.toPx()),
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(
            targetState = face,
            animationSpec = tween(150),
            modifier = Modifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
            label = "keyFace",
        ) { shown ->
            when (shown) {
                KeyFace.OpenMic -> parts.disc(look.accent, true) { parts.glyph(TalkGlyph.Mic, look.accent, 20.dp) }
                KeyFace.Holding -> parts.disc(tone, true) { parts.glyph(TalkGlyph.Mic, tone, 20.dp) }
                KeyFace.Uploading -> parts.disc(null, false) { parts.spinner() }
                KeyFace.Send ->
                    if (sendAllowed) {
                        parts.disc(look.accent, true) { parts.glyph(TalkGlyph.Send, look.accent, 16.dp) }
                    } else {
                        parts.disc(null, false) { parts.glyph(TalkGlyph.Send, look.faint, 16.dp) }
                    }
                KeyFace.QuietWrapUp -> parts.disc(look.accent, false) { parts.spinner() }
                KeyFace.Landing -> parts.disc(look.accent, true) { parts.glyph(TalkGlyph.Send, look.accent, 16.dp) }
                KeyFace.Mic -> parts.disc(look.accent, false) { parts.glyph(TalkGlyph.Mic, look.accent, 20.dp) }
                KeyFace.Idle -> parts.disc(null, false) { parts.glyph(TalkGlyph.Send, look.faint, 16.dp) }
            }
        }
    }
}
