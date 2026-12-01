package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.PermitKind
import com.prudnikweb.hypernova.ui.chat.AskStack
import com.prudnikweb.hypernova.ui.chat.Asks
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.chat.ChatRow
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.ui.fx.FrameAllowance
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.ui.chat.PostFadeIn
import com.prudnikweb.hypernova.ui.later.LaterRows
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.fx.Tempo
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.Settlement
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.ChatMoved
import com.prudnikweb.hypernova.ui.chat.RevealOlder
import com.prudnikweb.hypernova.data.Shortcut
import com.prudnikweb.hypernova.ui.theme.Spacing
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.TerminalAsk
import com.prudnikweb.hypernova.data.TtyBusy
import com.prudnikweb.hypernova.ui.chat.ToolRunRow
import com.prudnikweb.hypernova.ui.chat.ToolRuns
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.data.later.WaitingItem
import com.prudnikweb.hypernova.ui.chat.chatTail
import com.prudnikweb.hypernova.ui.chat.trackEnd
import com.prudnikweb.hypernova.ui.platform.wordsNow

// ─── What the list shows ────────────────────────────────────────────────────

/** What the chat's list draws now; see [chatListRows]. */
@Immutable
internal class ChatListRows(
    val rows: List<ChatRow>,
    val liveAt: Int,
    val tailKey: String,
    val liveRowKey: String?,
    val termAsk: TerminalAsk?,
)

/** One of the owner's messages drawn after the agent's output still arriving: queued, waiting here or held. */
private fun keptBack(item: Post): Boolean = item is Post.Mine && (item.linedUp || item.pending || item.held)

/** A tool's approval that was answered (and not denied) leaves the chat, as in Claude Code's terminal. */
private fun leavesTheChat(item: Post): Boolean =
    item is Post.Permit && item.category == PermitKind.Call && item.settled != null && item.settled != Settlement.Refused

internal fun chatListRows(items: List<Post>, termAsk: TerminalAsk? = null, showsAsk: (Post.Permit) -> Boolean = { true }): ChatListRows {
    val liveAt = items.indexOfLast { !keptBack(it) }
    val live = items.getOrNull(liveAt)
    val tails = ArrayList<String>(2)
    if (live != null) tails += chatTail(live)
    if (items.isNotEmpty() && liveAt != items.lastIndex) tails += chatTail(items.last())

    val (chat, waiting) = Asks.split(items.filterNot(::leavesTheChat))
    val shown = waiting.filter(showsAsk)
    val rows = ToolRuns.rows(chat).toMutableList()
    var dialog: TerminalAsk? = null
    if (shown.isNotEmpty()) {
        rows += ChatRow.Asks(shown)
    } else if (termAsk != null) {
        rows += ChatRow.TermAsk(termAsk)
        dialog = termAsk
    }
    val liveRowKey = live?.let { l -> rows.lastOrNull { it.has(l.rowId) }?.key }
    return ChatListRows(rows, liveAt, tails.joinToString("|"), liveRowKey, dialog)
}

/** Whether Claude is at work as far as anyone can tell (never while the link is down). */
internal fun chatWorking(hub: Station, s: Chat, items: List<Post>): Boolean {
    if (hub.reach.condition != ReachState.Open) return false
    if (hub.delivering(s.ref) || s.stage == ChatStage.Launching) return true
    return s.condition == ChatState.Busy && items.none { it is Post.Permit && it.settled == null }
}

// ─── Following ──────────────────────────────────────────────────────────────

/** Where the list's first row stands, to tell a backward scroll from a forward one. */
private fun LazyListState.spot(): Long = (firstVisibleItemIndex.toLong() shl 32) or firstVisibleItemScrollOffset.toLong()

/** Stops following when the owner drags or scrolls back; resumes when any scroll rests at the very end. */
@Composable
internal fun FollowWithTheList(list: LazyListState, setFollow: (Boolean) -> Unit) {
    val follow by rememberUpdatedState(setFollow)
    LaunchedEffect(list) {
        list.interactionSource.interactions.collect { if (it is DragInteraction.Start) follow(false) }
    }
    LaunchedEffect(list) {
        var from = list.spot()
        snapshotFlow { list.isScrollInProgress }.collect { scrolling ->
            if (scrolling) {
                from = list.spot()
            } else if (!list.canScrollForward) {
                follow(true)
            } else if (list.spot() < from) {
                follow(false)
            }
        }
    }
}

/** After "Show earlier" loads more, keeps the item that was first ([anchor]) where the eye is. */
@Composable
internal fun KeepPlaceOverEarlier(list: LazyListState, items: List<Post>, rows: List<ChatRow>, anchor: MutableState<String?>, above: () -> Int, settled: Boolean = false) {
    val latestRows by rememberUpdatedState(rows)
    val latestAbove by rememberUpdatedState(above)
    val count = items.size
    val seen = remember { intArrayOf(count) }
    LaunchedEffect(count) {
        if (seen[0] == count) return@LaunchedEffect
        seen[0] = count
        val key = anchor.value ?: return@LaunchedEffect
        val at = latestRows.indexOfFirst { it.has(key) }
        if (at <= 0) return@LaunchedEffect
        anchor.value = null
        if (settled) withFrameNanos { }
        list.scrollToItem(at - 1 + latestAbove())
    }
}

/** The frame rate the tail glides at: the live pace's, as the device warms or battery saver changes. */
@Composable
internal fun rememberGlideFps(): State<Int> {
    val motion = LocalMovement.current
    return rememberUpdatedState(FrameAllowance.frameRate(Tempo.Brisk, motion.load, motion.lowPower))
}

/** While following, keeps the list at its tail as it grows, and shows each new question or plan from its start once. */
@Composable
internal fun FollowChatTail(
    list: LazyListState, items: List<Post>, model: ChatListRows, working: Boolean, following: () -> Boolean, shownAsk: MutableState<String?>, above: () -> Int, also: Any? = null,
    showsAsk: (Post.Permit) -> Boolean = { true },
) {
    val fps by rememberGlideFps()
    val reduced = LocalMovement.current.subdued
    val latestItems by rememberUpdatedState(items)
    val latestModel by rememberUpdatedState(model)
    val latestFollowing by rememberUpdatedState(following)
    val latestAbove by rememberUpdatedState(above)
    val latestShows by rememberUpdatedState(showsAsk)
    val latestReduced by rememberUpdatedState(reduced)
    val latestFps by rememberUpdatedState(fps)
    LaunchedEffect(model.tailKey, also, items.size, working) {
        val now = latestItems
        if (!latestFollowing() || now.isEmpty()) return@LaunchedEffect
        val m = latestModel
        val live = (now.getOrNull(m.liveAt) as? Post.Permit)?.takeIf { latestShows(it) }
        // toShow names the ask by its approval's id when it has one; its row is found by its own key.
        val ask = Asks.toShow(live, shownAsk.value)
        var at = -1
        if (ask != null && live != null) {
            shownAsk.value = ask
            withFrameNanos { }
            at = latestModel.rows.indexOfFirst { it.has(live.rowId) }
        }
        if (at >= 0) {
            val row = at + latestAbove()
            if (latestReduced) list.scrollToItem(row) else list.animateScrollToItem(row)
        } else {
            trackEnd(list, latestFps, latestReduced)
        }
    }
}

// ─── The list's rows ────────────────────────────────────────────────────────

/** What shows when there's nothing to read yet. */
@Composable
internal fun ChatEmptyRow(hub: Station, sessionId: String) {
    val words = wordsNow()
    Column(Modifier.fillMaxWidth().padding(start = Spacing.side, end = Spacing.side, top = 8.dp)) {
        val error = hub.postsTrouble(sessionId)
        when {
            hub.fetchingPosts(sessionId) -> BusyLine(words.getString(Str.loading_conversation))
            error != null -> {
                Prose(error, style = Lettering.fine, color = Hue.alarm)
                if (hub.reach.condition == ReachState.Open) {
                    Spacer(Modifier.height(12.dp))
                    Button(words.getString(Str.try_again), onClick = { hub.refetchPosts(sessionId) })
                }
            }
            else -> Prose(words.getString(Str.empty_conversation), style = Lettering.fine, color = Hue.textDim)
        }
    }
}

/** A conversation row: fades in when new; never moves or fades out by itself. */
private fun Modifier.rowLook(scope: LazyItemScope): Modifier = with(scope) {
    fillMaxWidth().animateItem(fadeInSpec = PostFadeIn, placementSpec = null, fadeOutSpec = null)
}

internal fun LazyListScope.chatRows(
    hub: Station, sessionId: String, items: List<Post>, model: ChatListRows, working: Boolean, runOpen: SnapshotStateMap<String, Boolean>, anchor: MutableState<String?>,
    known: List<Shortcut>? = null, onMenu: ((Post) -> Unit)? = null, termAsk: @Composable (ChatRow.TermAsk, Modifier) -> Unit = { _, _ -> },
    later: List<WaitingItem> = emptyList(), onOpenLater: (String) -> Unit = {},
) {
    if (items.isEmpty()) {
        item(key = "empty") { ChatEmptyRow(hub, sessionId) }
        if (later.isNotEmpty()) item(key = "later") { LaterRows(hub, sessionId, later, onOpenLater) }
        return
    }
    if (hub.hasOlder(sessionId)) {
        val first = items.first().rowId
        item(key = "earlier") {
            RevealOlder(loading = hub.fetchingOlder(sessionId)) {
                anchor.value = first
                hub.fetchOlder(sessionId)
            }
        }
    }
    val rows = model.rows
    val askAt = rows.indexOfFirst { it is ChatRow.Asks || it is ChatRow.TermAsk }.let { if (it < 0) rows.size else it }
    val draw = RowDrawing(hub, sessionId, model, working, runOpen, known, onMenu, termAsk)
    for (i in 0 until askAt) draw.row(this, rows[i])
    if (later.isNotEmpty()) item(key = "later") { LaterRows(hub, sessionId, later, onOpenLater) }
    for (i in askAt until rows.size) draw.row(this, rows[i])
}

/** Draws the conversation's own rows into a list. */
private class RowDrawing(
    val hub: Station, val sessionId: String, val model: ChatListRows, val working: Boolean, val runOpen: SnapshotStateMap<String, Boolean>,
    val known: List<Shortcut>?, val onMenu: ((Post) -> Unit)?, val termAsk: @Composable (ChatRow.TermAsk, Modifier) -> Unit,
) {
    fun row(list: LazyListScope, row: ChatRow) {
        when (row) {
            is ChatRow.One -> list.item(key = row.key, contentType = "one") {
                TranscriptPost(hub, sessionId, row.item, Modifier.rowLook(this), known, onMenu)
            }
            is ChatRow.Run -> list.item(key = row.key, contentType = "run") {
                val open = runOpen[row.key] ?: false
                val live = row.running || (working && row.key == model.liveRowKey)
                ToolRunRow(row, open = open, live = live, onToggle = { runOpen[row.key] = !open }, modifier = Modifier.rowLook(this)) { inner ->
                    TranscriptPost(hub, sessionId, inner, Modifier.fillMaxWidth(), known, onMenu)
                }
            }
            is ChatRow.Asks -> list.item(key = row.key, contentType = "asks") {
                AskStack(row.asks, Modifier.rowLook(this)) { ask, m -> TranscriptPost(hub, sessionId, ask, m.fillMaxWidth()) }
            }
            is ChatRow.TermAsk -> list.item(key = row.ask.menuId, contentType = "termAsk") {
                termAsk(row, Modifier.rowLook(this))
            }
        }
    }
}

// ─── File edits ─────────────────────────────────────────────────────────────

/** The tools that write a file (Claude Code's own names). */
internal val WRITING_TOOLS: Set<String> = setOf("Write", "Edit", "MultiEdit", "NotebookEdit")

/** How many times the session changed a file: every file's change, and every finished, unfailed edit tool call. */
internal fun fileEdits(items: List<Post>): Int = items.count {
    it is Post.Patch || (it is Post.Call && !it.inFlight && !it.broke && it.action in WRITING_TOOLS)
}

// ─── Quick prompts ──────────────────────────────────────────────────────────

/** The same text again within this long of the last one sent is the same tap. */
private const val SAME_TAP_MS = 1500L

/** Sends a quick prompt as it is; a double tap sends once. A new function (and memory) per session. */
@Composable
internal fun rememberQuickSend(hub: Station, sessionId: String, onBusy: (String) -> Unit): (String) -> Unit {
    val latestHub by rememberUpdatedState(hub)
    val scope by rememberUpdatedState(LocalLifeScope.current)
    val opener by rememberUpdatedState(LocalLauncher.current)
    val toast by rememberUpdatedState(LocalFlash.current)
    val busy by rememberUpdatedState(onBusy)
    return remember(sessionId) {
        var lastText: String? = null
        var lastAt = 0L
        val send: (String) -> Unit = send@{ text ->
            val now = Kernel.platform.ticks.elapsed()
            if (text == lastText && now - lastAt < SAME_TAP_MS) return@send
            lastText = text
            lastAt = now
            scope.launch {
                val sent = try {
                    latestHub.deliver(sessionId, text)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
                sent.fold(
                    onSuccess = { to -> if (to != sessionId) opener.moveChat(to) },
                    onFailure = { e ->
                        when (e) {
                            is TtyBusy -> busy(e.unsentText)
                            is ChatMoved -> opener.moveChat(e.toward)
                            else -> toast(e.message ?: "")
                        }
                    },
                )
            }
        }
        send
    }
}
