package com.prudnikweb.hypernova.ui.term

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.prudnikweb.hypernova.data.Prefs
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.term.TermEvents
import com.prudnikweb.hypernova.data.term.TermSession
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Spacing
import kotlinx.coroutines.launch

/** A session's open terminal: the connection and its screen ([session]), and the panel's state ([state]). */
class LiveTerminal(val session: TermSession, val state: TerminalState) {
    /** The state's key before anyone asked to connect. */
    internal val unasked: Any = state.connectKey
}

/**
 * Keeps a session's terminal open while this is composed, wherever its view is drawn: connected, reconnected and
 * ended as the panel's [TerminalState] says, and closed (the session goes on) when this leaves. [prefs] keeps the
 * text's size.
 */
@Composable
fun rememberLiveTerminal(hub: Station, sessionId: String, prefs: Prefs): LiveTerminal {
    val scope = rememberCoroutineScope()
    val live = remember(hub, sessionId) {
        lateinit var state: TerminalState
        val session = TermSession(
            scope, prefs,
            TermEvents(
                state = { cols, rows, windows -> state.pageState(cols, rows, windows) },
                closed = { state.socketClosed() },
                exited = { state.sessionEnded() },
                scrolled = { state.onScrolled(it) },
            ),
        )
        state = TerminalState(
            connect = { hub.tty(sessionId).map { session.attach(it) } },
            hasTerminal = { hub.chat(sessionId)?.tty != null },
        )
        LiveTerminal(session, state)
    }
    val chat = hub.chat(sessionId)
    LaunchedEffect(live, chat == null, chat?.tty == null) {
        live.state.sessionPresence(chat != null, chat?.tty != null)
    }
    // Its own job: another ask to connect doesn't cut one that's under way, as on the phone.
    // Not before the view is ready: a job queued then would run just after it, beside the one the view asks for.
    LaunchedEffect(live, live.state.connectKey) {
        if (live.state.connectKey != live.unasked) scope.launch { live.state.connectNow() }
    }
    // Over for good: the socket goes.
    LaunchedEffect(live, live.state.status) {
        if (live.state.status == TerminalStatus.Ended) live.session.close()
    }
    DisposableEffect(live) { onDispose { live.session.close() } }
    return live
}

/** The panel's colours and type, as the phone's screen gives them. */
fun atlasTermLook(): TermLook = TermLook(
    background = Hue.ground,
    keyFill = Hue.text.copy(alpha = 0.14f),
    keyFillAccent = Hue.highlight.copy(alpha = 0.18f),
    ink = Hue.text,
    inkMuted = Hue.textDim,
    inkDisabled = Hue.textFaint,
    accent = Hue.highlight,
    scrim = Hue.ground.copy(alpha = 0.72f),
    body = Lettering.main,
    keyLabel = Lettering.codeSmall,
    side = Spacing.side,
)
