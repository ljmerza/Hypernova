package com.prudnikweb.hypernova.ui.later

import androidx.compose.ui.unit.Dp
import com.prudnikweb.hypernova.ui.theme.Spacing
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import com.prudnikweb.hypernova.data.Identity
import com.prudnikweb.hypernova.data.Enclosure
import com.prudnikweb.hypernova.data.HoldUp
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.ServerFiles
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.ServerStatus
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.Decode
import com.prudnikweb.hypernova.data.later.LaterStatus
import com.prudnikweb.hypernova.data.later.LaterTime
import com.prudnikweb.hypernova.data.later.LaterWords
import com.prudnikweb.hypernova.data.later.LocalLaterTime
import com.prudnikweb.hypernova.data.later.WaitingItem
import com.prudnikweb.hypernova.data.later.parseWaitingItems
import com.prudnikweb.hypernova.data.later.toJson
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.components.FrostedSheet
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.session.EncloseState
import com.prudnikweb.hypernova.ui.session.DeliveredDocuments
import com.prudnikweb.hypernova.ui.session.currentStall
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.ui.theme.Lettering
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONException

// What connects the send-later controls to this app: the sheets they sit in, and the hub's calls. The controls are this package's other files.

/** The controls' colours and type, from the theme, and [side]: where a row's words start, the screen's side margin unless said. */
@Composable
internal fun rememberLaterLook(side: Dp = Spacing.side): LaterLook {
    val reduced = LocalMovement.current.subdued
    return remember(reduced, side) {
        LaterLook(
            ink = Hue.text, muted = Hue.textMuted, faint = Hue.textDim, accent = Hue.highlight,
            warning = Hue.caution, danger = Hue.alarm, rule = Hue.rule, raised = Hue.ground800,
            title = Lettering.banner, body = Lettering.main, small = Lettering.fine, figure = Lettering.code,
            reducedMotion = reduced,
            side = side,
        )
    }
}

/** A send-later row's words in the chat: inside the chat's own column, so in from its edge as they always were. */
private val CHAT_ROW_SIDE = 16.dp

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
internal fun rememberWaitingLater(hub: Station, sessionId: String): List<WaitingItem> {
    val linked = hub.reach.condition == ReachState.Open
    LaunchedEffect(hub, sessionId, linked) { if (linked) hub.loadDeferred(sessionId) }
    val json = hub.deferredJson(sessionId)
    return remember(json) { parseWaitingItems(json) }
}

/** Each message's files, by its id, from the server's `documents`. The words and times are the controls' own parser's ([parseWaitingItems]). */
/**
 * The account's limit that holds a new session back now: one the account is resting under, not a model's own (the
 * server's window "llm_window": another model can start) and not one paid on credits. Null when none holds.
 */
internal fun limitThatHolds(account: Identity, now: Long): Identity.Cap? =
    account.capNow(now)?.takeIf { it.bucket != "llm_window" && !it.onCredits }

fun parseLaterFiles(json: String): Map<String, List<Enclosure>> = try {
    val items = JSONArray(json)
    buildMap {
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            val files = o.optJSONArray("documents") ?: continue
            val id = o.optString("ref")
            if (id.isNotEmpty()) put(id, (0 until files.length()).mapNotNull { j -> files.optJSONObject(j)?.let(Decode::enclosure) })
        }
    }
} catch (_: JSONException) {
    emptyMap()
}

@Composable
private fun rememberLaterFiles(hub: Station, sessionId: String): Map<String, List<Enclosure>> {
    val json = hub.deferredJson(sessionId)
    return remember(json) { parseLaterFiles(json) }
}

/** The chat's rows for them, beside the queued messages. A row with files shows them under it; a tap on one opens the row, as a tap on the row does. */
@Composable
internal fun LaterRows(hub: Station, sessionId: String, items: List<WaitingItem>, onOpen: (String) -> Unit) {
    val look = rememberLaterLook(side = CHAT_ROW_SIDE)
    val now = rememberNowMs()
    val files = rememberLaterFiles(hub, sessionId)
    LaterTimes {
        Column(Modifier.fillMaxWidth()) {
            for (item in items) {
                val attached = files[item.id].orEmpty()
                // A message of files alone has no words for its line: their names.
                val row = if (item.text.isBlank() && attached.isNotEmpty()) item.copy(text = attached.joinToString(", ") { it.name }) else item
                PendingRow(row, look, now, { onOpen(item.id) })
                if (attached.isNotEmpty()) DeliveredDocuments(attached, hub, { onOpen(item.id) }, Modifier.padding(start = CHAT_ROW_SIDE, end = CHAT_ROW_SIDE, bottom = 8.dp))
            }
        }
    }
}

/** What the server refused, inside the sheet: a toast would be behind it. */
@Composable
private fun LaterRefusal(text: String?) {
    if (text != null) Prose(text, style = Lettering.fine, color = Hue.alarm, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
}

private fun limitedNow(block: HoldUp?) = block != null && (block.cause == HoldUp.CAP || block.cause == HoldUp.LLM)

/**
 * The chooser for [text] and [attach]'s files, from a long press on Send. Nothing leaves the box until the server has taken it ([onSent]).
 * It's offered with every file on the server ([EncloseState.canWait]), and these are the files it opened with.
 */
@Composable
internal fun SendLaterSheet(hub: Station, session: Chat, text: String, attach: EncloseState, onSent: () -> Unit, onDismiss: () -> Unit) {
    val look = rememberLaterLook()
    val now = rememberNowMs()
    val scope = LocalLifeScope.current
    val files = remember(attach) { attach.documents.toList() }
    var refused by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    val block = currentStall(hub, session)
    FrostedSheet(LaterWords.sendLater(), onDismiss) {
        LaterTimes {
            LaterRefusal(refused)
            SendLaterChooser(
                look,
                sessionBusy = session.condition == ChatState.Busy || hub.delivering(session.ref),
                limited = limitedNow(block),
                limitResetsAtMs = block?.refillTime,
                nowMs = now,
                onChoose = { chosen ->
                    if (!sending) {
                        sending = true
                        refused = null
                        scope.launch {
                            // Files picked on the server wait as mentions in the words (data/ServerFiles.kt).
                            val (words, uploads) = ServerFiles.forSend(text, files)
                            hub.addDeferred(session.ref, words, chosen.toJson(), uploads.map { it.location })
                                .onSuccess {
                                    hub.loadDeferred(session.ref)
                                    files.forEach(attach::drop)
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
internal fun WaitingLaterSheet(hub: Station, session: Chat, items: List<WaitingItem>, id: String, onClose: () -> Unit) {
    val item = items.firstOrNull { it.id == id }
    if (item == null) {
        LaunchedEffect(id) { onClose() }
        return
    }
    val block = currentStall(hub, session)
    LaterItemSheet(
        hub, item, rememberLaterFiles(hub, session.ref)[id].orEmpty(),
        sessionBusy = session.condition == ChatState.Busy || hub.delivering(session.ref),
        limited = limitedNow(block), limitResetsAtMs = block?.refillTime,
        reload = { hub.loadDeferred(session.ref) }, onClose = onClose,
    )
}

/**
 * One item's sheet, the same wiring from a session's own rows and from the Scheduled page: edit, change when, cancel, send or start now, try
 * again, remove a file, and refusals inside it. [onOpenLast]: `Open the last one`, for a repeat that has started a new session.
 */
@Composable
private fun LaterItemSheet(
    hub: Station,
    item: WaitingItem,
    attached: List<Enclosure>,
    sessionBusy: Boolean,
    limited: Boolean,
    limitResetsAtMs: Long?,
    reload: suspend () -> Unit,
    onClose: () -> Unit,
    onOpenLast: (() -> Unit)? = null,
) {
    val id = item.id
    val look = rememberLaterLook()
    val now = rememberNowMs()
    val scope = LocalLifeScope.current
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
                    reload()
                    then()
                }
                .onFailure { refused = it.message.orEmpty() }
                .isSuccess
        }
    }
    FrostedSheet(LaterWords.waitingMessage(), onClose) {
        LaterTimes {
            LaterRefusal(refused)
            // Its files, around the controls: each can be taken off a message that hasn't gone, the words staying.
            if (attached.isNotEmpty()) {
                val remove = if (item.status == LaterStatus.Sent) null else ({ f: Enclosure -> act(call = { hub.editDeferred(item.id, attachments = (attached - f).map { it.location }) }); Unit })
                DeliveredDocuments(attached, hub, onOpen = null, Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), onRemove = remove)
            }
            if (changingWhen) {
                SendLaterChooser(
                    look,
                    sessionBusy = sessionBusy,
                    limited = limited,
                    limitResetsAtMs = limitResetsAtMs,
                    nowMs = now,
                    initial = item.whenToSend,
                    forNewSession = item.isNewSession,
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
                    onOpenLast = onOpenLast,
                )
            }
        }
    }
}

/**
 * The chooser for a new session, from a held Start. [post] sends what the form holds with the chosen time: the folder, agent, mode, words and
 * files are its own. What the server refuses is said inside the sheet; [onSent] closes the form.
 */
@Composable
fun StartLaterSheet(hub: Station, post: suspend (String) -> Result<Unit>, onSent: () -> Unit, onDismiss: () -> Unit) {
    val look = rememberLaterLook()
    val now = rememberNowMs()
    val scope = LocalLifeScope.current
    var refused by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    val limit = limitThatHolds(hub.identity, now)
    FrostedSheet(LaterWords.startLater(), onDismiss) {
        LaterTimes {
            LaterRefusal(refused)
            SendLaterChooser(
                look,
                sessionBusy = false,
                limited = limit != null,
                limitResetsAtMs = limit?.refillTime,
                nowMs = now,
                forNewSession = true,
                onChoose = { chosen ->
                    if (!sending) {
                        sending = true
                        refused = null
                        scope.launch {
                            post(chosen.toJson())
                                .onSuccess { onSent() }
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

/**
 * The Scheduled page's list: [ScheduledList] over [hub], or every server of [every] when given, as Statistics does, live from each server's
 * feed. Each row's sheet is the session's own rows' wiring. [onOpenSession]: `Open the last one`, the server and the session it started.
 */
@Composable
fun ScheduledBody(
    hub: Station,
    every: List<Pair<ServerStatus, Station>>?,
    onOpenSession: (Station, String) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val hubs = every?.map { it.second } ?: listOf(hub)
    for (h in hubs) {
        val linked = h.reach.condition == ReachState.Open
        LaunchedEffect(h, linked) { if (linked) h.loadScheduled() }
    }
    val look = rememberLaterLook()
    val now = rememberNowMs()
    val lists = hubs.map { h -> h to remember(h.scheduledJson()) { parseWaitingItems(h.scheduledJson()) } }
    val filesByHub = hubs.map { h -> h to remember(h.scheduledJson()) { parseLaterFiles(h.scheduledJson()) } }
    val owner = remember(lists) { buildMap { for ((h, l) in lists) for (i in l) put(i.id, h) } }
    val items = remember(lists, filesByHub) {
        lists.flatMap { (h, l) ->
            val names = filesByHub.first { it.first === h }.second
            l.map { i -> names[i.id].orEmpty().takeIf { i.text.isBlank() && it.isNotEmpty() }?.let { f -> i.copy(text = f.joinToString(", ") { it.name }) } ?: i }
        }
    }
    var open by remember { mutableStateOf<String?>(null) }
    LaterTimes {
        ScheduledList(
            items,
            sessionName = { id -> hubs.firstNotNullOfOrNull { it.chat(id)?.name?.takeIf(String::isNotBlank) } },
            look, now, onOpen = { open = it.id },
            modifier = modifier, contentPadding = contentPadding,
        )
        open?.let { id ->
            val h = owner[id]
            val item = h?.let { lists.first { (candidate, _) -> candidate === it }.second.firstOrNull { i -> i.id == id } }
            if (h == null || item == null) LaunchedEffect(id) { open = null }
            else {
                val session = item.sessionId?.let(h::chat)
                val block = session?.let { currentStall(h, it) }
                val limit = if (item.isNewSession) limitThatHolds(h.identity, now) else null
                LaterItemSheet(
                    h, item, filesByHub.first { it.first === h }.second[id].orEmpty(),
                    sessionBusy = session != null && (session.condition == ChatState.Busy || h.delivering(session.ref)),
                    limited = limit != null || limitedNow(block),
                    limitResetsAtMs = limit?.refillTime ?: block?.refillTime,
                    reload = { h.loadScheduled() },
                    onClose = { open = null },
                    onOpenLast = item.lastSessionId?.let { sid -> ({ open = null; onOpenSession(h, sid) }) },
                )
            }
        }
    }
}
