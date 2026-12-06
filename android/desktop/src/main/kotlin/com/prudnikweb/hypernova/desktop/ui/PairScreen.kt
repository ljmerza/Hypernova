package com.prudnikweb.hypernova.desktop.ui

import com.prudnikweb.hypernova.ui.components.Liveliness
import com.prudnikweb.hypernova.ui.components.FrostedCard
import com.prudnikweb.hypernova.ui.components.Capsule
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.ui.components.Orb
import com.prudnikweb.hypernova.ui.components.Ribbon
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.desktop.PairState
import com.prudnikweb.hypernova.desktop.Shell
import com.prudnikweb.hypernova.desktop.Ui

/** Paste a `hypernova pair` link: there's no camera to scan its code with. */
@Composable
fun EnrolScreen(shell: Shell, canCancel: Boolean) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        // Settings, for the debug log: a pairing that won't go is one of the things it's for.
        Capsule(Ui.desk_settings.text(), { shell.settings = true }, Modifier.align(Alignment.BottomCenter), kind = CapsuleKind.Faint, height = 32.dp)
        FrostedCard(Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
            Column(Modifier.padding(24.dp)) {
                Ribbon(Ui.enrol_caption.text())
                Spacer(Modifier.height(18.dp))
                when (val state = shell.pair) {
                    PairState.Idle -> Asking(shell, canCancel)
                    is PairState.Working -> Working(state)
                    is PairState.Failed -> Failed(state, shell)
                }
            }
        }
    }
}

@Composable
private fun Asking(shell: Shell, canCancel: Boolean) {
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Prose(if (canCancel) Ui.onb_title_add.text() else Ui.welcome_heading.text(), style = Lettering.banner)
    Spacer(Modifier.height(8.dp))
    Prose(Ui.desk_pair_help.text(), style = Lettering.fine, color = Hue.textMuted)
    Spacer(Modifier.height(18.dp))
    Prose(Ui.desk_pair_field.text().uppercase(), style = Lettering.caption, color = Hue.textDim)
    Spacer(Modifier.height(8.dp))
    val shape = RoundedCornerShape(10.dp)
    BasicTextField(
        value = shell.link,
        onValueChange = { shell.link = it },
        singleLine = true,
        textStyle = Lettering.code.copy(color = Hue.text),
        cursorBrush = SolidColor(Hue.highlight),
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focus)
            .onFocusChanged { focused = it.isFocused }
            .semantics { contentDescription = Ui.desk_pair_field.text() }
            .onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) {
                    shell.submit()
                    true
                } else false
            },
        decorationBox = { inner ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(Hue.ground900.copy(alpha = 0.9f), shape)
                    .border(1.dp, if (focused) Hue.highlightDim else Hue.rule, shape)
                    .padding(horizontal = 12.dp, vertical = 11.dp),
            ) {
                if (shell.link.isEmpty()) Prose(Ui.welcome_insert_cue.text(), style = Lettering.code, color = Hue.textDim, maxLines = 1)
                inner()
            }
        },
    )
    Spacer(Modifier.height(18.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
        if (canCancel) Capsule(Ui.enrol_return.text(), shell::cancelAdding, kind = CapsuleKind.Faint)
        Capsule(Ui.welcome_enrol.text(), shell::submit, kind = CapsuleKind.Main, enabled = shell.link.isNotBlank())
    }
}

@Composable
private fun Working(state: PairState.Working) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Orb(Liveliness.Busy)
        Spacer(Modifier.padding(start = 10.dp))
        Prose(Ui.enrol_active.format(state.name), style = Lettering.banner)
    }
}

@Composable
private fun Failed(state: PairState.Failed, shell: Shell) {
    Prose(state.title, style = Lettering.banner, color = Hue.alarm)
    Spacer(Modifier.height(8.dp))
    Prose(state.body, style = Lettering.fine, color = Hue.textMuted)
    Spacer(Modifier.height(18.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
        Capsule(Ui.enrol_return.text(), shell::closePair, kind = CapsuleKind.Faint)
        val again = state.link
        if (again != null) Capsule(Ui.welcome_enrol.text(), { shell.pairWith(again) }, kind = CapsuleKind.Main)
    }
}
