package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.ui.components.PopupSheet
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Identity
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering
import kotlinx.coroutines.delay

/**
 * Signing in from anywhere (a /login from the box or the Commands tab, Sign in here on a session's
 * card): subscription or API, then [SignInPanel]'s address and code. It closes when the sign-in has
 * finished, and a sign-in left running stays on the server for this sheet to show again.
 */
@Composable
fun SignInSheet(hub: Station, onDismiss: () -> Unit) {
    val toast = LocalFlash.current
    val done = stringResource(R.string.signin_done)
    val login = hub.identity.signinFlow
    var started by remember { mutableStateOf(login != null) }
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
    PopupSheet(stringResource(R.string.signin_sheet_title), onDismiss, null, true) {
        said?.let {
            Prose(it, style = Lettering.fine, color = Hue.alarm)
            Spacer(Modifier.height(10.dp))
        }
        if (login == null && hub.identity.condition == Identity.FINE) {
            Prose(stringResource(R.string.signin_replaces, hub.computer.name), style = Lettering.fine, color = Hue.textMuted)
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
