package com.prudnikweb.hypernova.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.platform.rememberCopier
import com.prudnikweb.hypernova.ui.platform.stringResource

/**
 * The one server command that signs isolated sessions in and stores the token (`hypernova isolated token --setup`, the
 * server's [command]), while the server has none (owner, 2026-12-08): what it does in a line, the command in monospace,
 * wrapping rather than cut, and Copy, which puts exactly the command on the clipboard with the app's usual confirmation.
 * Settings' Isolated part and New session's Isolated switch show it.
 */
@Composable
fun IsolatedTokenCommand(command: String, modifier: Modifier = Modifier) {
    val look = kitLook()
    val copier = rememberCopier()
    val flash = LocalFlash.current
    val copied = stringResource(Str.thread_clipped)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText(AnnotatedString(stringResource(Str.iso_token_does)), Modifier.fillMaxWidth(), style = look.body.copy(color = look.muted), softWrap = true)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            // Ligatures off: the mono font would join `--` into one long dash, and this is to be read and typed as it is.
            val code = look.body.copy(color = look.ink, fontFamily = look.mono, fontFeatureSettings = "liga 0, calt 0")
            BasicText(AnnotatedString(command), Modifier.weight(1f), style = code, softWrap = true)
            Button(stringResource(Str.iso_copy), {
                copier.copy("Hypernova", command)
                if (!copier.saysCopied) flash(copied)
            })
        }
    }
}
