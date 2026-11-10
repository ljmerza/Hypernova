package com.prudnikweb.hypernova.ui.term

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.term.TermKey
import com.prudnikweb.hypernova.data.term.TermWords

private val PanelShape = RoundedCornerShape(12.dp)
private val ButtonShape = RoundedCornerShape(8.dp)
private const val FadeMs = 150

/** The screen's body: the terminal surface with its quiet messages on top, and the key row under it. */
@Composable fun TerminalPanel(
    state: TerminalState, look: TermLook,
    surface: @Composable (Modifier) -> Unit,
    onKey: (TermKey) -> Unit, onPaste: () -> Unit, onKeyboard: () -> Unit, onLatest: () -> Unit, onBack: () -> Unit,
    words: TermWords = TermWords.default, modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().background(look.background)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            surface(Modifier.fillMaxSize())
            val status = state.status
            if (status == TerminalStatus.Connecting && state.info == null) {
                BasicText(
                    words.connecting,
                    Modifier.align(Alignment.TopStart).padding(start = look.side, top = 20.dp, end = 20.dp, bottom = 20.dp),
                    style = look.body.copy(color = look.inkMuted),
                )
            }
            BackToLatest(
                visible = status == TerminalStatus.Live && state.scrolledAway,
                label = words.backToLatest, look = look, onClick = onLatest,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = look.side, bottom = 16.dp),
            )
            when (status) {
                TerminalStatus.Lost ->
                    MessagePanel(state.problem ?: words.lost, words.connectAgain, look) { state.reconnect() }
                TerminalStatus.Ended ->
                    MessagePanel(words.ended, words.back, look, onBack)
                else -> Unit
            }
        }
        TermKeyRow(state, look, onKey, onPaste, onKeyboard, words)
    }
}

/** Appears and leaves with a quick fade. */
@Composable
private fun BackToLatest(visible: Boolean, label: String, look: TermLook, onClick: () -> Unit, modifier: Modifier) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(FadeMs)),
        exit = fadeOut(tween(FadeMs)),
    ) {
        PanelButton(label, look, onClick)
    }
}

/** A centred panel over the scrim, which keeps taps from reaching the terminal under it. */
@Composable
private fun MessagePanel(message: String, action: String, look: TermLook, onAction: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(look.scrim)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .padding(horizontal = look.side, vertical = 24.dp)
                .widthIn(max = 360.dp)
                .clip(PanelShape)
                .background(look.background)
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BasicText(message, style = look.body.copy(color = look.ink, textAlign = TextAlign.Center))
            Spacer(Modifier.height(16.dp))
            PanelButton(action, look, onAction)
        }
    }
}

@Composable
private fun PanelButton(label: String, look: TermLook, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(ButtonShape)
            .background(look.keyFill)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(label, style = look.keyLabel.copy(color = look.ink))
    }
}
