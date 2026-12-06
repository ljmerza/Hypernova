package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.ui.components.PopupDialog
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Asides
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.WentBack
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.ChatMoved
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.chat.rememberChatClock
import com.prudnikweb.hypernova.ui.components.SheetButton
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.ui.console.ConsoleRow
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.LocalConsole
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.popupConsoleLook
import kotlinx.coroutines.launch

/*
 * The session pop-up's Conversation section (owner, 2026-11-10: "you can clear the conversation you can already
 * compact anytime and you can rewind"): Compact,
 * Rewind… and Clear…, for a Claude Code session. Rewind… lists the owner's messages, newest first, and asks before
 * going back to one through the existing rewind (docs/PROTOCOL.md, "Rewind"); Clear… asks, then types /clear into
 * the session's terminal as the box's commands are (docs/PROTOCOL.md, "After /clear"). Nothing here is on the chat
 * screen itself.
 */

/** One of the owner's messages in the rewind list: its first line, the replies after it, and whether it can be gone back to. */
internal data class RewindChoice(val item: Post.Mine, val firstLine: String, val repliesAfter: Int, val ask: BacktrackAsk?)

/**
 * The owner's own messages in [items], newest first: the ones the message menu would offer Rewind to here for, and
 * the first one too, which can't be (nothing is before it; [RewindChoice.ask] is null). Claude Code's own commands,
 * shell lines, side questions and messages not on the server yet aren't turns of the conversation, so they aren't
 * listed. [RewindChoice.repliesAfter]: Claude's replies from it to the end, what a rewind takes away with it.
 */
internal fun rewindChoices(session: Chat, items: List<Post>): List<RewindChoice> {
    val out = ArrayList<RewindChoice>()
    for ((i, item) in items.withIndex()) {
        if (item !is Post.Mine || item.delivery != null || item.rowId.startsWith(Asides.KEY)) continue
        if (item.invocation?.category == "local" || item.invocation?.category == "shell_command") continue
        val first = item.content.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: continue
        val replies = items.subList(i, items.size).count { it is Post.Reply }
        out += RewindChoice(item, first, replies, backtrackAsk(session, items, item))
    }
    return out.asReversed()
}

/** What Clear… can do for a session. */
internal enum class ClearOffer {
    /** Typed into its terminal, or its `claude agents` job through `claude attach`. */
    Yes,
    /** Run by the server through the SDK, or with no terminal open now: nothing to type /clear into. */
    NoTerminal,
    /** In a terminal Hypernova doesn't hold: nothing can be typed into it from here. */
    Watched,
    /** Ended: there's no conversation going on to empty. */
    None,
}

internal fun clearOffer(s: Chat): ClearOffer = when {
    s.codex || s.stage == ChatStage.Over -> ClearOffer.None
    s.tty != null || s.agentJob != null -> ClearOffer.Yes
    s.startedIn == "tty" -> ClearOffer.Watched
    else -> ClearOffer.NoTerminal
}

/** Which of the section's pop-ups is open. */
private sealed interface ConversationPopUp {
    data object List : ConversationPopUp
    data class Confirm(val choice: RewindChoice) : ConversationPopUp
    data object Clear : ConversationPopUp
}

/**
 * The section, its pop-ups over the session pop-up. [compact]: the sheet's Compact as it was, null where it can't be
 * sent. [onDismiss] closes the session pop-up once a rewind or a clear has gone through. [rewindOf]: the server's rewind.
 */
@Composable
internal fun ColumnScope.ConversationPart(
    hub: Station,
    session: Chat,
    compact: (() -> Unit)?,
    onDismiss: () -> Unit,
    rewindOf: suspend (sessionId: String, eventId: String) -> Result<WentBack>,
) {
    if (session.codex) return
    var open by remember(session.ref) { mutableStateOf<ConversationPopUp?>(null) }
    SheetSeam(stringResource(Str.conv_seam))
    if (compact != null) SheetLink(stringResource(Str.thread_condense), null, compact)
    SheetLink(stringResource(Str.conv_rewind), null, { open = ConversationPopUp.List })
    when (val offer = clearOffer(session)) {
        ClearOffer.Yes -> SheetLink(stringResource(Str.conv_clear), null, { open = ConversationPopUp.Clear })
        ClearOffer.NoTerminal, ClearOffer.Watched ->
            NotHere(stringResource(Str.conv_clear), stringResource(if (offer == ClearOffer.Watched) Str.conv_clear_watched else Str.conv_clear_no_terminal))
        ClearOffer.None -> Unit
    }
    val takeRewound = rememberTakeRewound(hub)
    when (val p = open) {
        null -> Unit
        ConversationPopUp.List -> RewindList(hub, session, onPick = { open = ConversationPopUp.Confirm(it) }, onDismiss = { open = null })
        is ConversationPopUp.Confirm -> RewindConfirmDialog(
            session, p.choice, rewindOf,
            onRewound = { r -> open = null; onDismiss(); takeRewound(r) },
            onBack = { open = ConversationPopUp.List },
        )
        ConversationPopUp.Clear -> ClearConfirmDialog(hub, session, onCleared = { open = null; onDismiss() }, onBack = { open = null })
    }
}

/** A row of the section that can't be used for this session: its name, dimmed, with why under it, and no tap. */
@Composable
private fun NotHere(text: String, why: String) {
    LocalConsole.current?.let { look ->
        ConsoleRow(text, look, Modifier.fillMaxWidth().padding(bottom = 8.dp), detail = why, enabled = false)
        return
    }
    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp)) {
        Prose(text, style = Lettering.fine, color = Hue.textDim)
        Prose(why, style = Lettering.fine, color = Hue.textDim)
    }
}

/**
 * Rewind…'s list: the owner's messages, newest first, each its first line whole (wrapped, never cut), when it was said
 * and how many replies came after it; a tap opens the confirm. The first message says why it can't be gone back to.
 * "Show earlier" fetches more of the conversation where the chat hasn't yet.
 */
@Composable
private fun RewindList(hub: Station, session: Chat, onPick: (RewindChoice) -> Unit, onDismiss: () -> Unit) {
    val items = hub.posts(session.ref)
    val choices = remember(items, session) { rewindChoices(session, items) }
    val res = wordsNow()
    val clock = rememberChatClock()
    val now = remember { System.currentTimeMillis() }
    val times = hub.chatTimes(session.ref)
    ChatDrawer(stringResource(Str.conv_rewind_list_title), onDismiss) {
        val look = LocalConsole.current ?: popupConsoleLook()
        Prose(stringResource(Str.conv_rewind_list_title), style = Lettering.banner, color = Hue.text)
        Spacer(Modifier.height(6.dp))
        Prose(stringResource(Str.conv_rewind_list_hint), style = Lettering.fine, color = Hue.textMuted)
        Spacer(Modifier.height(14.dp))
        if (choices.isEmpty()) Prose(stringResource(Str.conv_rewind_none), style = Lettering.fine, color = Hue.textDim, modifier = Modifier.padding(bottom = 12.dp))
        for (c in choices) {
            val replies = if (c.repliesAfter == 0) stringResource(Str.conv_no_replies) else pluralStringResource(Plural.conv_replies_after, c.repliesAfter, c.repliesAfter)
            val time = times.at(c.item.rowId)?.let { clock.scrolled(res, it, now) }
            val chevron: (@Composable (Color) -> Unit)? = if (c.ask != null) { tint -> Emblem(Mark.Caret, size = 11.dp, color = tint) } else null
            ConsoleRow(
                c.firstLine, look, Modifier.fillMaxWidth().padding(bottom = 8.dp),
                detail = if (c.ask == null) stringResource(Str.conv_rewind_first) else replies,
                end = time,
                enabled = c.ask != null,
                trail = chevron,
                onClick = if (c.ask != null) { { onPick(c) } } else null,
            )
        }
        if (hub.hasOlder(session.ref)) {
            ConsoleRow(stringResource(Str.older_display), look, Modifier.fillMaxWidth().padding(bottom = 8.dp), tone = look.muted, onClick = { hub.fetchOlder(session.ref) })
        }
        Spacer(Modifier.height(4.dp))
    }
}

/**
 * Rewind to here?: the owner's words, then what the existing rewind's confirm says it does to a session at work or in
 * a terminal, then Cancel and Rewind. A refusal shows here, under the words, and the pop-up stays for another try.
 */
@Composable
private fun RewindConfirmDialog(
    session: Chat, choice: RewindChoice, rewindOf: suspend (String, String) -> Result<WentBack>,
    onRewound: (WentBack) -> Unit, onBack: () -> Unit,
) {
    val appScope = LocalLifeScope.current
    // Only a message that can be gone back to opens this.
    val ask = choice.ask ?: return
    var busy by remember { mutableStateOf(false) }
    var refused by remember { mutableStateOf<String?>(null) }
    PopupDialog(
        onDismiss = { if (!busy) onBack() },
        title = stringResource(Str.thread_backtrack_heading),
        line = stringResource(Str.conv_rewind_line),
        secondary = SheetButton(stringResource(Str.abort), { if (!busy) onBack() }, CapsuleKind.Faint),
        primary = SheetButton(stringResource(if (busy) Str.thread_backtracking else Str.thread_backtrack_go), {
            if (busy) return@SheetButton
            busy = true
            refused = null
            appScope.launch {
                rewindOf(session.ref, choice.item.rowId)
                    .onSuccess(onRewound)
                    .onFailure { refused = it.message.orEmpty(); busy = false }
            }
        }, CapsuleKind.Main, active = !busy),
        body = {
            Prose("> " + choice.firstLine, style = Lettering.codeSmall, color = Hue.textMuted)
            when (ask.running) {
                RewindRunning.No -> null
                RewindRunning.Working -> Str.chat_rewind_working
                RewindRunning.Waiting -> Str.chat_rewind_waiting
            }?.takeUnless { ask.stays }?.let {
                Spacer(Modifier.height(10.dp))
                Prose(stringResource(it), style = Lettering.fine, color = Hue.caution)
            }
            if (ask.stays || ask.terminalCloses) {
                Spacer(Modifier.height(8.dp))
                Prose(stringResource(if (ask.stays) Str.chat_rewind_stays else Str.chat_rewind_closes), style = Lettering.fine, color = Hue.textDim)
            }
            Refused(refused)
        },
    )
}

/**
 * Start fresh?: Clear types /clear into the session as the box sends a command (held while Claude works, as Claude
 * Code would hold it), and the screen goes on in the session the terminal moves to. A refusal shows here.
 */
@Composable
private fun ClearConfirmDialog(hub: Station, session: Chat, onCleared: () -> Unit, onBack: () -> Unit) {
    val appScope = LocalLifeScope.current
    val opener = LocalLauncher.current
    var busy by remember { mutableStateOf(false) }
    var refused by remember { mutableStateOf<String?>(null) }
    val working = session.condition == ChatState.Busy || session.stage == ChatStage.Launching
    val said = refused
    val body: (@Composable ColumnScope.() -> Unit)? = if (working || said != null) {
        {
            if (working) Prose(stringResource(Str.conv_clear_working), style = Lettering.fine, color = Hue.caution)
            Refused(said)
        }
    } else null
    PopupDialog(
        onDismiss = { if (!busy) onBack() },
        title = stringResource(Str.conv_clear_title),
        line = stringResource(Str.conv_clear_line),
        secondary = SheetButton(stringResource(Str.abort), { if (!busy) onBack() }, CapsuleKind.Faint),
        primary = SheetButton(stringResource(if (busy) Str.conv_clearing else Str.conv_clear_go), {
            if (busy) return@SheetButton
            busy = true
            refused = null
            appScope.launch {
                hub.deliver(session.ref, CLEAR)
                    .onSuccess { id ->
                        onCleared()
                        // The answer names the session the terminal went on in: the screen follows it.
                        if (id != session.ref) opener.moveChat(id)
                    }
                    .onFailure { e ->
                        if (e is ChatMoved) {
                            onCleared()
                            opener.moveChat(e.toward)
                        } else {
                            refused = e.message.orEmpty()
                            busy = false
                        }
                    }
            }
        }, CapsuleKind.Main, active = !busy),
        body = body,
    )
}

/** What the server said no with, in place: the pop-up's window is over the app's toast. */
@Composable
private fun Refused(words: String?) {
    if (words.isNullOrBlank()) return
    Spacer(Modifier.height(10.dp))
    Prose(words, style = Lettering.fine, color = Hue.alarm)
}

private const val CLEAR = "/clear"
