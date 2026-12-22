package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Identity
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose
import kotlinx.coroutines.delay

/**
 * Signing in on [hub]'s server: subscription or API, then [AuthPanel]'s address and code. It asks to be put away ([onDismiss]) when the sign-in
 * has finished or is cancelled, and a sign-in left running stays on the server to be shown again. What it answers is drawn inside the app's own
 * frame for it: the phone's sheet, this window's side.
 */
@Composable
fun rememberSignInBody(hub: Station, onDismiss: () -> Unit): @Composable () -> Unit {
    val toast = LocalFlash.current
    val done = stringResource(Str.signin_done)
    val login = hub.identity.signinFlow
    var started by rememberSaveable { mutableStateOf(login != null) }
    var cancelled by remember { mutableStateOf(false) }
    LaunchedEffect(login != null) {
        if (login != null) started = true
        else if (started) {
            if (!cancelled) toast(done)
            onDismiss()
        }
    }
    // The app's toasts draw behind a sheet: what the panel has to say (a code turned away) goes in it.
    var said by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(said) {
        if (said != null) {
            delay(8_000)
            said = null
        }
    }
    return {
        said?.let {
            Prose(it, style = Lettering.fine, color = Hue.alarm)
            Spacer(Modifier.height(10.dp))
        }
        if (hub.identity.signinFlow == null && hub.identity.condition == Identity.FINE) {
            Prose(stringResource(Str.signin_replaces, hub.computer.name), style = Lettering.fine, color = Hue.textMuted)
            Spacer(Modifier.height(12.dp))
        }
        CompositionLocalProvider(LocalFlash provides { said = it }) {
            AuthPanel(
                hub, hub.computer.name, choosing = true,
                onCancel = {
                    cancelled = true
                    if (hub.identity.signinFlow == null) onDismiss()
                },
            )
        }
    }
}
