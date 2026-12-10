package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.AgentSettingsTooOld
import com.prudnikweb.hypernova.data.IsolatedAsk
import com.prudnikweb.hypernova.data.IsolatedCalls
import com.prudnikweb.hypernova.data.IsolatedSetup
import com.prudnikweb.hypernova.data.Isolation
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.ui.components.DetailRow
import com.prudnikweb.hypernova.ui.components.EntryCaption
import com.prudnikweb.hypernova.ui.components.IconKey
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.PopupDialog
import com.prudnikweb.hypernova.ui.components.SheetButton
import com.prudnikweb.hypernova.ui.components.SwitchRow
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.settings.IsolatedTokenCommand
import com.prudnikweb.hypernova.ui.theme.Hue

/**
 * Whether [hub]'s server can start an isolated session now: its [setup] (null while asked, or when it couldn't say),
 * [failure] in words when asking failed, [tooOld] when the server has no isolated sessions at all. [hub] is the server
 * asked, for the way to its Isolated sessions page.
 */
@Immutable
data class IsolatedReadiness(val setup: IsolatedSetup? = null, val failure: String? = null, val tooOld: Boolean = false, val hub: Station? = null) {
    val isReady: Boolean get() = setup?.isReady == true

    /** Whether the server offers isolated sessions: it answered their settings, or they couldn't be read; not an older server, nor before it answers. */
    val offered: Boolean get() = !tooOld && (setup != null || failure != null)
}

/**
 * Asks [hub]'s server whether isolated sessions can start (docs/PROTOCOL.md, "Isolated sessions", "From the apps"): once,
 * and again whenever [again] changes, keeping the last answer meanwhile (a server's settings page passes the screen on top,
 * so it reads them again on coming back from their page).
 */
@Composable
fun rememberIsolatedReadiness(hub: Station, again: Any? = null): IsolatedReadiness {
    var r by remember(hub) { mutableStateOf(IsolatedReadiness(hub = hub)) }
    LaunchedEffect(hub, again) {
        val got = IsolatedCalls(hub).setup()
        r = got.fold(
            { IsolatedReadiness(setup = it, hub = hub) },
            { e -> IsolatedReadiness(failure = e.message?.takeIf { m -> m.isNotBlank() }, tooOld = e is AgentSettingsTooOld, hub = hub) },
        )
    }
    return r
}

/**
 * The new session's Isolated part (owner, 2026-12-08): its switch, and while it's on ([ask] not null) its network line
 * (Local network or Internet only, as the server's "Allow local network" sets it; owner, 2026-12-09) and the extra folders,
 * each read-only unless its switch says writable.
 * While the server can't start one, the switch is off and says why and how to fix it, in the server's words; when the
 * token is what's missing, the command that stores it follows, with Copy ([IsolatedTokenCommand]); then a button that
 * opens the server's Isolated sessions page ([com.prudnikweb.hypernova.ui.Launcher.isolatedSettings]). [onAddFolder]
 * opens the host's folder picker, whose pick the host adds with [IsolatedAsk.withFolder]. The phone's new-session sheet and
 * the desktop's new-session pane use it.
 *
 * The host offers no attachments and no new project while it's on (owner, 2026-12-08), and keeps a draft that already has
 * them: then, while it's on, this says under the switch that [hasFiles]' files or [isNewProject]'s new project can't go
 * with an isolated session, and the host's Start waits ([IsolatedAsk.takes]).
 */
@Composable
fun IsolatedStartPart(
    ask: IsolatedAsk?,
    readiness: IsolatedReadiness,
    onAsk: (IsolatedAsk?) -> Unit,
    onAddFolder: () -> Unit,
    modifier: Modifier = Modifier,
    hasFiles: Boolean = false,
    isNewProject: Boolean = false,
) {
    val on = ask != null
    val why = when {
        on -> stringResource(Str.iso_switch_on)
        readiness.isReady -> stringResource(Str.iso_switch_about)
        readiness.tooOld -> stringResource(Str.iso_too_old)
        readiness.setup != null -> readiness.setup.guidance ?: stringResource(Str.iso_not_ready)
        readiness.failure != null -> readiness.failure
        else -> stringResource(Str.iso_checking)
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SwitchRow(
            stringResource(Str.iso_switch), on, { want -> onAsk(if (want) IsolatedAsk(network = readiness.setup?.askNetwork ?: Isolation.INTERNET) else null) },
            Modifier.fillMaxWidth(), detail = why, enabled = on || readiness.isReady,
        )
        // Not ready for want of the token: the command that fixes it, to copy and run on the server.
        if (!on && readiness.setup?.needsToken == true) readiness.setup.tokenCommand?.let { IsolatedTokenCommand(it) }
        // Not ready: the way straight to the server's Isolated sessions page, where it's fixed (owner, 2026-12-09).
        if (!on && readiness.setup != null && !readiness.isReady) readiness.hub?.let { h ->
            val opener = LocalLauncher.current
            Button(stringResource(Str.iso_open_settings), { opener.isolatedSettings(h) }, glyph = Mark.Wrench)
        }
        if (ask == null) return@Column
        val caution = kitLook().body.copy(color = Hue.caution)
        if (hasFiles) BasicText(AnnotatedString(stringResource(Str.iso_left_files)), Modifier.fillMaxWidth(), style = caution)
        if (isNewProject) BasicText(AnnotatedString(stringResource(Str.iso_left_new)), Modifier.fillMaxWidth(), style = caution)
        // The network isn't chosen here: the server's "Allow local network" sets it, and this line says which.
        val lan = ask.network == Isolation.LAN
        DetailRow(stringResource(Str.iso_network), stringResource(if (lan) Str.iso_net_lan_short else Str.iso_net_internet_short))
        BasicText(
            AnnotatedString("${stringResource(if (lan) Str.iso_net_lan_does else Str.iso_net_internet_does)} ${stringResource(Str.iso_net_where)}"),
            Modifier.fillMaxWidth(), style = kitLook().body.copy(color = Hue.textMuted), softWrap = true,
        )
        EntryCaption(stringResource(Str.iso_folders))
        for (f in ask.folders) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SwitchRow(
                    f.location, f.isWritable, { w -> onAsk(ask.writable(f.location, w)) }, Modifier.weight(1f),
                    detail = stringResource(if (f.isWritable) Str.iso_writable else Str.iso_read_only),
                )
                IconKey(Mark.Close, stringResource(Str.iso_folder_remove, f.location), { onAsk(ask.withoutFolder(f.location)) })
            }
        }
        if (ask.folders.isEmpty()) {
            BasicText(AnnotatedString(stringResource(Str.iso_folders_none)), Modifier.fillMaxWidth(), style = kitLook().body.copy(color = Hue.textMuted))
        }
        if (ask.canAddFolder) Button(stringResource(Str.iso_folder_add), onAddFolder, glyph = Mark.Add)
    }
}

/**
 * The one-tap confirm before an isolated session starts, in the owner's words (2026-12-08): what it can do in [folder]
 * without asking. [onYes] starts it with `confirmIsolated`, which the server requires; No, Back and a tap outside call [onNo].
 */
@Composable
fun IsolatedConfirm(folder: String, ask: IsolatedAsk, onYes: () -> Unit, onNo: () -> Unit) {
    PopupDialog(
        onDismiss = onNo,
        title = stringResource(Str.iso_confirm_title),
        eyebrow = stringResource(Str.iso_eyebrow),
        primary = SheetButton(stringResource(Str.iso_confirm_yes), onYes, CapsuleKind.Risky),
        secondary = SheetButton(stringResource(Str.iso_confirm_no), onNo),
        tint = Hue.caution,
    ) {
        val look = kitLook()
        BasicText(AnnotatedString(stringResource(Str.iso_confirm_words, folder)), Modifier.fillMaxWidth(), style = look.body.copy(color = look.ink), softWrap = true)
        Spacer(Modifier.height(10.dp))
        val net = stringResource(if (ask.network == Isolation.LAN) Str.iso_net_lan_short else Str.iso_net_internet_short)
        BasicText(AnnotatedString(stringResource(Str.iso_confirm_net, net)), Modifier.fillMaxWidth(), style = look.body.copy(color = look.muted), softWrap = true)
        for (f in ask.folders) {
            val how = stringResource(if (f.isWritable) Str.iso_writable else Str.iso_read_only)
            BasicText(AnnotatedString("${f.location} · $how"), Modifier.fillMaxWidth(), style = look.body.copy(color = look.muted, fontFamily = look.mono), softWrap = true)
        }
    }
}
