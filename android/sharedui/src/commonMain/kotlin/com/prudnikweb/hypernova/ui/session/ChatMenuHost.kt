package com.prudnikweb.hypernova.ui.session

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.prudnikweb.hypernova.data.AttachDrafts
import com.prudnikweb.hypernova.data.Asides
import com.prudnikweb.hypernova.data.DraftFile
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.ui.LocalAppScope
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.data.Phase
import com.prudnikweb.hypernova.data.Rewound
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.WaitingEdit
import com.prudnikweb.hypernova.ui.platform.wordsNow

/** How long a rewind's answer waits for the new session to reach the app, and how often it looks. */
private const val ARRIVAL_WAIT_MS = 4_000L
private const val ARRIVAL_LOOK_MS = 100L

/** The server's words for a command's kind and a session's origin that matter here. */
private const val KIND_LOCAL = "local"
private const val KIND_SHELL = "shell_command"
private const val ORIGIN_TTY = "tty"

private fun Item.onServer(): Boolean = this is Item.User && status == null

@Composable
internal fun ChatMenuHost(hub: Hub, session: Session, items: List<Item>, menuKey: String?, onQuote: (String) -> Unit, onDismiss: () -> Unit) {
    // One waiting message being changed at a time, for this session only.
    var edit by remember(session.id) { mutableStateOf<WaitingEdit?>(null) }
    val takeRewound = rememberTakeRewound(hub)

    val item = menuKey?.let { key -> items.firstOrNull { it.key == key } }
    if (item != null) {
        val rewind = remember(items, item, session) { if (session.codex) null else rewindAsk(session, items, item) }
        MessageMenu(
            hub = hub,
            item = item,
            rewind = rewind,
            onQuote = onQuote,
            onRewound = takeRewound,
            onDismiss = onDismiss,
            sessionId = session.id,
            onWaitingEdit = { edit = it },
        )
    }

    edit?.let { open ->
        WaitingEditSheet(hub, open, onClose = { if (edit === open) edit = null })
    }
}

@Composable
internal fun rememberTakeRewound(hub: Hub): (Rewound) -> Unit {
    val scope by rememberUpdatedState(LocalAppScope.current)
    val opener by rememberUpdatedState(LocalOpener.current)
    val toast by rememberUpdatedState(LocalToast.current)
    val strings by rememberUpdatedState(wordsNow())
    val currentHub by rememberUpdatedState(hub)
    return remember<(Rewound) -> Unit> {
        { r ->
            AttachDrafts.giveBack(r.sessionId, r.text)
            for (file in r.files) {
                val draft = DraftFile(AttachDrafts.nextId(), file.name, file.isImage)
                draft.attachment = file
                draft.thumb = SharedUi.platform.images.cached(file.path)
                AttachDrafts.add(r.sessionId, draft)
            }
            val hubNow = currentHub
            val openerNow = opener
            val toastNow = toast
            val rewound = strings.getString(Str.chat_rewound)
            scope.launch {
                // The new session usually comes over the live link first; a screen opened before it would close.
                withTimeoutOrNull(ARRIVAL_WAIT_MS) {
                    while (hubNow.session(r.sessionId) == null) delay(ARRIVAL_LOOK_MS)
                }
                openerNow.switchSession(r.sessionId)
                toastNow(r.originalStays ?: rewound)
            }
        }
    }
}

internal fun rewindAsk(session: Session, items: List<Item>, item: Item): RewindAsk? {
    if (item !is Item.User || item.status != null) return null
    val kind = item.command?.kind
    if (kind == KIND_LOCAL || kind == KIND_SHELL) return null
    val at = items.indexOfFirst { it.key == item.key }
    if (at < 0) return null
    if ((0 until at).none { items[it].onServer() }) return null

    val from = items.subList(at, items.size)
    val yours = from.count { it.onServer() && !it.key.startsWith(Asides.KEY) }
    val replies = from.count { it is Item.Assistant }

    val ended = session.phase == Phase.Ended
    val running = when {
        ended -> RewindRunning.No
        session.state == SessionState.NeedsYou -> RewindRunning.Waiting
        session.state == SessionState.Working || session.agentsRunning > 0 || session.queued > 0 -> RewindRunning.Working
        else -> RewindRunning.No
    }
    val closable = session.term != null || session.agentJob != null
    return RewindAsk(
        sessionId = session.id,
        yours = yours,
        replies = replies,
        running = running,
        terminalCloses = !ended && closable,
        stays = !ended && session.origin == ORIGIN_TTY && !closable,
    )
}
