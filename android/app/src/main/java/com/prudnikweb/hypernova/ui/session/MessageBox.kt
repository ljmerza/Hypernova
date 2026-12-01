package com.prudnikweb.hypernova.ui.session

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.voice.BoxVoice
import com.prudnikweb.hypernova.ui.components.ShortcutHighlight
import com.prudnikweb.hypernova.data.ShortcutCall
import com.prudnikweb.hypernova.ui.console.ConsoleMessageBox
import com.prudnikweb.hypernova.data.EnterKey
import com.prudnikweb.hypernova.ui.components.EnterKeyPref
import com.prudnikweb.hypernova.data.EnterKeys
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.data.voice.KeyInput
import com.prudnikweb.hypernova.ui.theme.LocalConsole
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.theme.Easing
import com.prudnikweb.hypernova.ui.voice.TalkWords
import com.prudnikweb.hypernova.ui.voice.VoiceBox
import com.prudnikweb.hypernova.ui.voice.VoiceKey
import com.prudnikweb.hypernova.ui.theme.atlasConsoleLook
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.platform.enterKey

/**
 * The prompt box: a paperclip ([onTray], null for none), the files waiting to go, the text and Send. While the box is
 * empty and the server offers voice, Send is the mic. [onSendLater]: a long press on Send, while the box has words or
 * files that can go later.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PromptBox(
    text: String,
    hint: String,
    onText: (String) -> Unit,
    attach: EncloseState,
    trayOpen: Boolean,
    onTray: (() -> Unit)?,
    voiceBox: VoiceBox,
    modifier: Modifier = Modifier,
    onSendLater: (() -> Unit)? = null,
) {
    val v = voiceBox.voice
    val field = rememberComposerField(text, onText)
    val paste = if (onTray != null) rememberPasteReceiver(attach, field) else null

    val setting = EnterKeyPref.state(LocalContext.current).value
    val sends = setting == EnterKey.Send

    // The guard outlives compositions, so it reads the latest text through a state holder.
    val latestText = rememberUpdatedState(text)
    val moves = remember(v, attach) { EnterMoves(v, attach, latestText) }
    val shiftEnter = remember { BooleanArray(1) }
    val scope = rememberCoroutineScope()
    val guard = remember(sends) {
        if (sends) EnterGuard(shiftEnter) { scope.launch { if (moves.canEnter()) moves.enter() } } else null
    }

    val look = atlasConsoleLook()
    val base = look.body
    val words = base.copy(fontSize = base.fontSize * (13f / 12f), lineHeight = base.lineHeight * (19f / 17f))
    val filesEmpty = attach.documents.isEmpty()
    val dimRange = v.dimRange
    val output = remember(dimRange, filesEmpty) { ComposerLook(dimRange, filesEmpty) }
    val hasContent = text.isNotBlank() || !filesEmpty

    ConsoleMessageBox(
        look,
        modifier = modifier.fillMaxWidth().animateContentSize(tween(Easing.POPUP, easing = Easing.Swift)),
        top = if (filesEmpty) null else {
            {
                CompositionLocalProvider(LocalConsole provides look) {
                    StagedStrip(attach.documents, attach::drop, Modifier.padding(top = 10.dp), onRetry = attach::tryAgain)
                }
            }
        },
        start = if (onTray == null) null else {
            { CompositionLocalProvider(LocalConsole provides look) { EncloseButton(trayOpen, onTray) } }
        },
        field = {
            Box(contentAlignment = Alignment.CenterStart) {
                if (field.text.isEmpty()) {
                    BasicText(if (v.micOpen) TalkWords.GO_AHEAD else hint, style = words.copy(color = look.dim))
                }
                var fieldModifier = Modifier.fillMaxWidth().focusRequester(voiceBox.focus)
                if (sends) {
                    fieldModifier = fieldModifier.enterKey(
                        setting,
                        canSend = { moves.canEnter() },
                        onSend = { moves.enter() },
                        shiftEnter = { shiftEnter[0] = it },
                    )
                }
                if (paste != null) fieldModifier = fieldModifier.contentReceiver(paste)
                BasicTextField(
                    state = field,
                    modifier = fieldModifier,
                    inputTransformation = guard,
                    textStyle = words.copy(color = look.ink),
                    keyboardOptions = KeyboardOptions(imeAction = if (sends) ImeAction.Send else ImeAction.Default),
                    onKeyboardAction = if (sends) KeyboardActionHandler { if (moves.canEnter()) moves.enter() } else null,
                    lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 6),
                    cursorBrush = SolidColor(look.live),
                    outputTransformation = output,
                )
            }
        },
        end = {
            VoiceKey(
                voiceBox,
                send = hasContent,
                canSend = hasContent && !attach.transferring,
                uploading = attach.transferring,
                onHold = onSendLater,
                square = true,
            )
        },
    )
}

/** Can enter and enter, reading the voice, the files and the latest text fresh on every call. */
private class EnterMoves(private val v: BoxVoice, private val attach: EncloseState, private val text: State<String>) {
    fun canEnter(): Boolean = when {
        v.openMic -> true
        v.micOpen -> false
        else -> v.hearing != null ||
            ((text.value.isNotBlank() || attach.documents.isNotEmpty()) && !attach.transferring)
    }

    fun enter() {
        if (v.openMic) v.input(KeyInput.End)
        v.sendWhenReady()
    }
}

/** The box's field for a String the caller owns ([text], [onText]). */
@Composable
internal fun rememberComposerField(text: String, onText: (String) -> Unit): TextFieldState {
    val state = remember { TextFieldState(text, TextRange(text.length)) }
    // The last text this field handed out or was given; read and written on the main thread only.
    val last = remember { arrayOf(text) }
    val latestOnText by rememberUpdatedState(onText)

    SideEffect {
        if (text != last[0]) {
            last[0] = text
            if (state.text.toString() != text) state.setTextAndPlaceCursorAtEnd(text)
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { now ->
            if (now != last[0]) {
                last[0] = now
                latestOnText(now)
            }
        }
    }
    return state
}

/** How the box draws its text: styles only, the text and its offsets stay as typed. */
internal data class ComposerLook(val tail: IntRange?, val commands: Boolean) : OutputTransformation {
    override fun TextFieldBuffer.transformOutput() {
        val whole = asCharSequence().toString()
        if (commands) {
            ShortcutCall.nameRange(whole)?.let { lead ->
                val start = lead.first.coerceIn(0, whole.length)
                val end = (lead.last + 1).coerceIn(start, whole.length)
                if (end > start) addStyle(ShortcutHighlight.Head, start, end)
            }
        }
        if (tail != null) {
            val start = tail.first.coerceIn(0, whole.length)
            val end = (tail.last + 1).coerceIn(0, whole.length)
            if (end > start) addStyle(SpanStyle(color = Hue.textMuted), start, end)
        }
    }
}

/** Enter on Send, for a keyboard that types a new line instead of pressing Send. */
internal class EnterGuard(private val shiftEnter: BooleanArray, private val typed: () -> Unit) : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        if (shiftEnter[0]) {
            shiftEnter[0] = false
            return
        }
        if (EnterKeys.typedNewline(originalText, asCharSequence())) {
            revertAllChanges()
            typed()
        }
    }
}
