package io.github.ljmerza.nebrio.ui.home

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.ui.components.CapsuleKind
import io.github.ljmerza.nebrio.ui.components.PopupDialog
import io.github.ljmerza.nebrio.ui.components.SheetButton
import io.github.ljmerza.nebrio.ui.components.kitLook
import io.github.ljmerza.nebrio.ui.console.body
import io.github.ljmerza.nebrio.ui.platform.stringResource
import io.github.ljmerza.nebrio.ui.theme.Hue

/**
 * Claude Code's trust question for a new session's folder, asked here because a background session has no screen to ask
 * it on (owner, 2026-12-07): [folder] as the server named it and [words], Claude Code's own, then what Yes does.
 * [onYes] is the one-tap confirm the server requires before it trusts the folder; No, Back and a tap outside call [onNo],
 * which trusts and starts nothing. The phone's new-session sheet and the desktop's new-session pane use it.
 */
@Composable
fun FolderTrustCard(folder: String, words: List<String>, onYes: () -> Unit, onNo: () -> Unit) {
    PopupDialog(
        onDismiss = onNo,
        title = stringResource(Str.trust_title),
        eyebrow = stringResource(Str.trust_eyebrow),
        primary = SheetButton(stringResource(Str.trust_yes), onYes, CapsuleKind.Risky),
        secondary = SheetButton(stringResource(Str.trust_no), onNo),
        tint = Hue.caution,
    ) {
        val look = kitLook()
        BasicText(AnnotatedString(folder), Modifier.fillMaxWidth(), style = look.body.copy(color = look.ink, fontFamily = look.mono), softWrap = true)
        for (w in words) {
            Spacer(Modifier.height(10.dp))
            BasicText(AnnotatedString(w), Modifier.fillMaxWidth(), style = look.body.copy(color = look.ink), softWrap = true)
        }
        Spacer(Modifier.height(10.dp))
        BasicText(AnnotatedString(stringResource(Str.trust_does)), Modifier.fillMaxWidth(), style = look.body.copy(color = look.muted), softWrap = true)
    }
}
