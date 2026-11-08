package com.prudnikweb.hypernova.ui.later

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Blocked
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.LinkState
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.data.later.LaterStatus
import com.prudnikweb.hypernova.data.later.LaterTime
import com.prudnikweb.hypernova.data.later.LaterWords
import com.prudnikweb.hypernova.data.later.LocalLaterTime
import com.prudnikweb.hypernova.data.later.WaitingItem
import com.prudnikweb.hypernova.data.later.parseWaitingItems
import com.prudnikweb.hypernova.data.later.toJson
import com.prudnikweb.hypernova.ui.LocalAppScope
import com.prudnikweb.hypernova.ui.components.GlassSheet
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.session.activeBlock
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import com.prudnikweb.hypernova.ui.theme.Type
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// What connects the send-later controls to this app: the sheets they sit in, and the hub's calls. The controls are this package's other files.

/** The controls' colours and type, from the theme. */
@Composable
internal fun rememberLaterLook(): LaterLook {
    val reduced = LocalMotion.current.reduced
    return remember(reduced) {
        LaterLook(
            ink = HN.ink, muted = HN.inkMuted, faint = HN.inkDim, accent = HN.accent,
            warning = HN.amber, danger = HN.danger, rule = HN.line, raised = HN.bg800,
            title = Type.title, body = Type.body, small = Type.small, figure = Type.mono,
            reducedMotion = reduced,
        )
    }
}

/** This device's zone and clock, for what's inside. */
@Composable
private fun LaterTimes(content: @Composable () -> Unit) {
    val hours24 = SharedUi.platform.clock.style().is24Hour
    CompositionLocalProvider(LocalLaterTime provides remember(hours24) { LaterTime.system().copy(use24Hour = hours24) }, content = content)
}

/** The clock for "Today at 9:00 PM" and "Sent 2 minutes ago". */
@Composable
private fun rememberNowMs(): Long {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(30_000)
            value = System.currentTimeMillis()
        }
    }
    return now
}

/** The session's send-later messages, asked for each time the link comes up. The server's live updates reach the same list. */
@Composable
internal fun rememberWaitingLater(hub: Hub, sessionId: String): List<WaitingItem> {
    val linked = hub.link.state == LinkState.Connected
    LaunchedEffect(hub, sessionId, linked) { if (linked) hub.loadDeferred(sessionId) }
    val json = hub.deferredJson(sessionId)
    return remember(json) { parseWaitingItems(json) }
}

/** The chat's rows for them, beside the queued messages. */
@Composable
internal fun LaterRows(items: List<WaitingItem>, onOpen: (String) -> Unit) {
    val look = rememberLaterLook()
    val now = rememberNowMs()
    LaterTimes {
        Column(Modifier.fillMaxWidth()) {
            for (item in items) WaitingRow(item, look, now, { onOpen(item.id) })
        }
    }
}

/** What the server refused, inside the sheet: a toast would be behind it. */
@Composable
private fun LaterRefusal(text: String?) {
    if (text != null) HText(text, style = Type.small, color = HN.danger, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
}

private fun limitedNow(block: Blocked?) = block != null && (block.kind == Blocked.LIMIT || block.kind == Blocked.MODEL)

/** The chooser for [text], from a long press on Send. Nothing leaves the box until the server has taken it ([onSent]). */
@Composable
internal fun SendLaterSheet(hub: Hub, session: Session, text: String, onSent: () -> Unit, onDismiss: () -> Unit) {
    val look = rememberLaterLook()
    val now = rememberNowMs()
    val scope = LocalAppScope.current
    var refused by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    val block = activeBlock(hub, session)
    GlassSheet(LaterWords.sendLater(), onDismiss) {
        LaterTimes {
            LaterRefusal(refused)
            SendLaterChooser(
                look,
                sessionBusy = session.state == SessionState.Working || hub.sending(session.id),
                limited = limitedNow(block),
                limitResetsAtMs = block?.resetsAt,
                nowMs = now,
                onChoose = { chosen ->
                    if (!sending) {
                        sending = true
                        refused = null
                        scope.launch {
                            hub.addDeferred(session.id, text, chosen.toJson())
                                .onSuccess {
                                    hub.loadDeferred(session.id)
                                    onSent()
                                }
                                .onFailure { refused = it.message.orEmpty() }
                            sending = false
                        }
                    }
                },
                onCancel = onDismiss,
            )
        }
    }
}

/** The save a tap has just started, for the send that follows it. */
private class LaterTap(var saving: Deferred<Boolean>? = null)

/** One waiting message opened ([id]). Its sheet closes if the message goes. */
@Composable
internal fun WaitingLaterSheet(hub: Hub, session: Session, items: List<WaitingItem>, id: String, onClose: () -> Unit) {
    val item = items.firstOrNull { it.id == id }
    if (item == null) {
        LaunchedEffect(id) { onClose() }
        return
    }
    val look = rememberLaterLook()
    val now = rememberNowMs()
    val scope = LocalAppScope.current
    var refused by remember(id) { mutableStateOf<String?>(null) }
    var changingWhen by remember(id) { mutableStateOf(false) }
    // Send now first saves a changed text, in the same tap: if that's refused, nothing goes with the old words.
    // A tap's two calls come before the next composition, so a save left here is from this tap or none.
    val tap = remember(id) { LaterTap() }
    SideEffect { tap.saving = null }
    fun act(after: Deferred<Boolean>? = null, call: suspend () -> Result<Unit>, then: () -> Unit = {}): Deferred<Boolean> {
        if (after == null) refused = null
        return scope.async {
            if (after != null && !after.await()) return@async false
            call()
                .onSuccess {
                    hub.loadDeferred(session.id)
                    then()
                }
                .onFailure { refused = it.message.orEmpty() }
                .isSuccess
        }
    }
    val block = activeBlock(hub, session)
    GlassSheet(LaterWords.waitingMessage(), onClose) {
        LaterTimes {
            LaterRefusal(refused)
            if (changingWhen) {
                SendLaterChooser(
                    look,
                    sessionBusy = session.state == SessionState.Working || hub.sending(session.id),
                    limited = limitedNow(block),
                    limitResetsAtMs = block?.resetsAt,
                    nowMs = now,
                    initial = item.whenToSend,
                    onChoose = { chosen -> act(call = { hub.editDeferred(item.id, whenJson = chosen.toJson()) }, then = { changingWhen = false }) },
                    onCancel = { changingWhen = false },
                )
            } else {
                WaitingDetail(
                    item, look, now,
                    onSaveText = { words -> tap.saving = act(call = { hub.editDeferred(item.id, text = words) }) },
                    onChangeWhen = { changingWhen = true },
                    onCancelIt = { act(call = { hub.cancelDeferred(item.id) }, then = onClose) },
                    onTryAgain = {
                        act(after = tap.saving, call = { if (item.status == LaterStatus.Held || item.status == LaterStatus.Failed) hub.retryDeferred(item.id) else hub.sendDeferredNow(item.id) })
                    },
                    onClose = onClose,
                )
            }
        }
    }
}
