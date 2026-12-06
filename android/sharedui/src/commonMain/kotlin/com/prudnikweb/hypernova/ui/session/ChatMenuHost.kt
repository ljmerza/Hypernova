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
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.data.Asides
import com.prudnikweb.hypernova.data.DraftDocument
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.WentBack
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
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

private fun Post.onServer(): Boolean = this is Post.Mine && delivery == null

@Composable
internal fun ChatMenuFrame(hub: Station, session: Chat, items: List<Post>, menuKey: String?, onQuote: (String) -> Unit, onDismiss: () -> Unit) {
    // One waiting message being changed at a time, for this session only.
    var edit by remember(session.ref) { mutableStateOf<WaitingEdit?>(null) }
    val takeRewound = rememberTakeRewound(hub)

    val item = menuKey?.let { key -> items.firstOrNull { it.rowId == key } }
    if (item != null) {
        val rewind = remember(items, item, session) { if (session.codex) null else backtrackAsk(session, items, item) }
        PostMenu(
            hub = hub,
            item = item,
            rewind = rewind,
            onQuote = onQuote,
            onRewound = takeRewound,
            onDismiss = onDismiss,
            sessionId = session.ref,
            onWaitingEdit = { edit = it },
        )
    }

    edit?.let { open ->
        WaitingEditSheet(hub, open, onClose = { if (edit === open) edit = null })
    }
}

@Composable
internal fun rememberTakeRewound(hub: Station): (WentBack) -> Unit {
    val scope by rememberUpdatedState(LocalLifeScope.current)
    val opener by rememberUpdatedState(LocalLauncher.current)
    val toast by rememberUpdatedState(LocalFlash.current)
    val strings by rememberUpdatedState(wordsNow())
    val currentHub by rememberUpdatedState(hub)
    return remember<(WentBack) -> Unit> {
        { r ->
            EncloseDrafts.handBack(r.chatId, r.content)
            for (file in r.documents) {
                val draft = DraftDocument(EncloseDrafts.freshId(), file.name, file.picture)
                draft.upload = file
                draft.preview = SharedUi.platform.images.cached(file.location)
                EncloseDrafts.put(r.chatId, draft)
            }
            val hubNow = currentHub
            val openerNow = opener
            val toastNow = toast
            val rewound = strings.getString(Str.thread_backtracked)
            scope.launch {
                // The new session usually comes over the live link first; a screen opened before it would close.
                withTimeoutOrNull(ARRIVAL_WAIT_MS) {
                    while (hubNow.chat(r.chatId) == null) delay(ARRIVAL_LOOK_MS)
                }
                openerNow.moveChat(r.chatId)
                toastNow(r.originalStays ?: rewound)
            }
        }
    }
}

internal fun backtrackAsk(session: Chat, items: List<Post>, item: Post): BacktrackAsk? {
    if (item !is Post.Mine || item.delivery != null) return null
    val kind = item.invocation?.category
    if (kind == KIND_LOCAL || kind == KIND_SHELL) return null
    val at = items.indexOfFirst { it.rowId == item.rowId }
    if (at < 0) return null
    if ((0 until at).none { items[it].onServer() }) return null

    val from = items.subList(at, items.size)
    val yours = from.count { it.onServer() && !it.rowId.startsWith(Asides.KEY) }
    val replies = from.count { it is Post.Reply }

    val ended = session.stage == ChatStage.Over
    val running = when {
        ended -> RewindRunning.No
        session.condition == ChatState.YourTurn -> RewindRunning.Waiting
        session.condition == ChatState.Busy || session.busyWorkerCount > 0 || session.waitingCount > 0 -> RewindRunning.Working
        else -> RewindRunning.No
    }
    val closable = session.tty != null || session.agentJob != null
    return BacktrackAsk(
        chatId = session.ref,
        mine = yours,
        responses = replies,
        running = running,
        terminalCloses = !ended && closable,
        stays = !ended && session.startedIn == ORIGIN_TTY && !closable,
    )
}
