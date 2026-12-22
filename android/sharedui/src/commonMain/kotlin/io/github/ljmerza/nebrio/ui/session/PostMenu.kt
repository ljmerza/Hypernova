package io.github.ljmerza.nebrio.ui.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import io.github.ljmerza.nebrio.ui.components.Button
import io.github.ljmerza.nebrio.ui.components.ButtonKind
import io.github.ljmerza.nebrio.data.ChatCalls
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Prose
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.Post
import io.github.ljmerza.nebrio.ui.LocalLifeScope
import io.github.ljmerza.nebrio.ui.theme.LocalConsole
import io.github.ljmerza.nebrio.ui.LocalFlash
import io.github.ljmerza.nebrio.ui.chat.Markdown
import io.github.ljmerza.nebrio.ui.message.MessageAction
import io.github.ljmerza.nebrio.ui.message.MessageActionsBody
import io.github.ljmerza.nebrio.ui.message.MessageLook
import io.github.ljmerza.nebrio.data.Plural
import io.github.ljmerza.nebrio.data.WentBack
import io.github.ljmerza.nebrio.ui.platform.SharedUi
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.data.WaitingEdit
import io.github.ljmerza.nebrio.ui.console.body
import io.github.ljmerza.nebrio.ui.platform.pluralStringResource
import io.github.ljmerza.nebrio.ui.chat.rememberChatClock
import io.github.ljmerza.nebrio.ui.platform.rememberCopier
import io.github.ljmerza.nebrio.ui.platform.rememberHaptics
import io.github.ljmerza.nebrio.ui.platform.stringResource
import io.github.ljmerza.nebrio.ui.console.strong
import io.github.ljmerza.nebrio.ui.platform.wordsNow

/** What a rewind would stop on the server: nothing, a turn under way, or a question waiting for the owner. */
enum class RewindRunning { No, Working, Waiting }

/**
 * What the Rewind confirmation tells: the session [chatId] goes back to before the message, losing [mine] of the
 * owner's messages and [responses] replies; [running] what it stops; [terminalCloses] the session's terminal or job
 * closes; [stays] the old session stays beside the new one.
 */
data class BacktrackAsk(
    val chatId: String, val mine: Int, val responses: Int,
    val running: RewindRunning = RewindRunning.No, val terminalCloses: Boolean = false, val stays: Boolean = false,
)

/** The owner's words as a quote at the head of a new message, cut to about [max] characters. */
internal fun cited(text: String, max: Int = 1200): String {
    var words = text.trim()
    if (words.length > max) {
        val space = words.lastIndexOf(' ', max)
        val cut = if (space > max / 2) space else max
        words = words.substring(0, cut).trimEnd() + " …"
    }
    return words.lines().joinToString("\n") { if (it.isBlank()) ">" else "> $it" } + "\n\n"
}

private enum class MenuPage { Actions, Select, Rewind }

private object ActionId {
    const val COPY = "copy"
    const val QUOTE = "quote"
    const val SELECT = "select"
    const val REWIND = "rewind"
}

@Composable
internal fun PostMenu(
    hub: Station,
    item: Post,
    rewind: BacktrackAsk?,
    onQuote: (String) -> Unit,
    onRewound: (WentBack) -> Unit,
    onDismiss: () -> Unit,
    sessionId: String? = null,
    onWaitingEdit: (WaitingEdit) -> Unit = {},
) {
    if (item is Post.Mine && item.changeable) {
        PendingMenu(hub, item, onDismiss, sessionId, onWaitingEdit)
        return
    }
    val words = item.menuText()
    if (words == null) {
        val dismiss by rememberUpdatedState(onDismiss)
        LaunchedEffect(item) { dismiss() }
        return
    }
    var page by remember(item.rowId) { mutableStateOf(MenuPage.Actions) }
    when (page) {
        MenuPage.Actions -> ActionsPage(hub, item, words, rewind, sessionId, onQuote, onDismiss) { page = it }
        MenuPage.Select -> SelectPage(item, words, onDismiss)
        MenuPage.Rewind ->
            if (rewind == null) {
                val dismiss by rememberUpdatedState(onDismiss)
                LaunchedEffect(Unit) { dismiss() }
            } else {
                RewindPage(item, rewind, onRewound, onDismiss)
            }
    }
}

@Composable
private fun menuLook(): MessageLook {
    val console = LocalConsole.current
    return if (console != null) {
        MessageLook(
            ink = console.ink, muted = console.muted, faint = console.dim, caution = console.ask,
            rule = console.line, pressed = console.pressed,
            title = console.strong, body = console.body, small = console.body,
            box = console.panel, line = console.line, square = true, gap = 8.dp,
        )
    } else {
        MessageLook(
            ink = Hue.text, muted = Hue.textMuted, faint = Hue.textDim, caution = Hue.caution,
            rule = Hue.rule, pressed = Hue.text.copy(alpha = 0.08f),
            title = Lettering.main, body = Lettering.fine, small = Lettering.fine,
        )
    }
}

@Composable
private fun ActionsPage(
    hub: Station,
    item: Post,
    words: String,
    rewind: BacktrackAsk?,
    sessionId: String?,
    onQuote: (String) -> Unit,
    onDismiss: () -> Unit,
    toPage: (MenuPage) -> Unit,
) {
    val strings = wordsNow()
    val copier = rememberCopier()
    val haptics = rememberHaptics()
    val toast = LocalFlash.current
    val clock = rememberChatClock()
    val openedAt = remember(item.rowId) { System.currentTimeMillis() }

    val author = when {
        item is Post.Mine -> stringResource(Str.user_self)
        sessionId?.let { hub.chat(it) }?.codex == true -> stringResource(Str.engine_worker_codex)
        else -> stringResource(Str.anthropic_agent)
    }
    val time = sessionId?.let { hub.chatTimes(it).at(item.rowId) }?.let { clock.exact(strings, it, openedAt) }
    val preview = remember(item) {
        if (item is Post.Reply) plainWords(words).ifEmpty { words } else words
    }

    val actions = buildList {
        add(MessageAction(ActionId.COPY, stringResource(Str.thread_clip), { tint -> ChatEmblem(ChatMark.Duplicate, color = tint) }))
        add(MessageAction(ActionId.QUOTE, stringResource(Str.thread_cite), { tint -> ChatEmblem(ChatMark.Cite, color = tint) }))
        if (SharedUi.platform.input.menuTakesThePress) {
            add(MessageAction(ActionId.SELECT, stringResource(Str.thread_mark), { tint -> ChatEmblem(ChatMark.Pick, color = tint) }))
        }
        if (rewind != null) {
            add(MessageAction(ActionId.REWIND, stringResource(Str.thread_backtrack), { tint -> ChatEmblem(ChatMark.Backtrack, color = tint) }, caution = true))
        }
    }

    ChatDrawer(title = stringResource(Str.thread_picker_heading), onDismiss = onDismiss, asMenu = true) {
        MessageActionsBody(
            author = author,
            time = time,
            preview = preview,
            actions = actions,
            look = menuLook(),
            onAction = { id ->
                haptics.tick()
                when (id) {
                    ActionId.COPY -> {
                        copier.copy(strings.getString(Str.thread_clip), words)
                        if (!copier.saysCopied) toast(strings.getString(Str.thread_clipped))
                        onDismiss()
                    }
                    ActionId.QUOTE -> {
                        onQuote(cited(words))
                        onDismiss()
                    }
                    ActionId.SELECT -> toPage(MenuPage.Select)
                    ActionId.REWIND -> toPage(MenuPage.Rewind)
                }
            },
        )
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun SelectPage(item: Post, words: String, onDismiss: () -> Unit) {
    ChatDrawer(title = stringResource(Str.thread_mark), onDismiss = onDismiss) {
        Prose(stringResource(Str.thread_mark_cue), style = Lettering.fine, color = Hue.textDim)
        Spacer(Modifier.height(12.dp))
        SelectionContainer {
            if (item is Post.Reply) {
                Markdown(words, color = Hue.text, streaming = item.stillComing)
            } else {
                Prose(words, style = Lettering.main, color = Hue.text)
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Button(stringResource(Str.thread_dismiss), onClick = onDismiss, kind = ButtonKind.Quiet)
        }
    }
}

@Composable
private fun RewindPage(item: Post, ask: BacktrackAsk, onRewound: (WentBack) -> Unit, onDismiss: () -> Unit) {
    val scope = LocalLifeScope.current
    val toast = LocalFlash.current
    val dismiss by rememberUpdatedState(onDismiss)
    val rewound by rememberUpdatedState(onRewound)
    var running by remember(item.rowId) { mutableStateOf(false) }
    val close = { if (!running) dismiss() }

    val go = go@{
        if (running) return@go
        running = true
        val sessionId = ask.chatId
        val eventId = item.rowId
        scope.launch {
            val answer = try {
                ChatCalls.backtrack(sessionId, eventId)
            } catch (e: CancellationException) {
                running = false
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            answer.fold(
                onSuccess = {
                    // Stays marked as running: the menu is closing, and a second rewind must not start meanwhile.
                    dismiss()
                    rewound(it)
                },
                onFailure = {
                    running = false
                    toast(it.message ?: "")
                },
            )
        }
        Unit
    }

    ChatDrawer(title = stringResource(Str.thread_backtrack_heading), onDismiss = close) {
        val room = Modifier.height(10.dp)
        Prose(stringResource(Str.thread_backtrack_heading), style = Lettering.banner, color = Hue.text)
        if (!ask.stays) {
            val stops = when (ask.running) {
                RewindRunning.Working -> stringResource(Str.chat_rewind_working)
                RewindRunning.Waiting -> stringResource(Str.chat_rewind_waiting)
                RewindRunning.No -> null
            }
            if (stops != null) {
                Spacer(room)
                Prose(stops, style = Lettering.main, color = Hue.caution)
            }
        }
        val yours = pluralStringResource(Plural.thread_backtrack_yours, ask.mine, ask.mine)
        val lost = if (ask.responses > 0) {
            stringResource(Str.thread_backtrack_both, yours, pluralStringResource(Plural.thread_backtrack_responses, ask.responses, ask.responses))
        } else {
            yours
        }
        Spacer(room)
        Prose(stringResource(Str.thread_backtrack_detail, lost), style = Lettering.main, color = Hue.textMuted)
        Spacer(room)
        Prose(stringResource(Str.thread_backtrack_documents), style = Lettering.fine, color = Hue.caution)
        if (ask.stays || ask.terminalCloses) {
            Spacer(room)
            Prose(
                stringResource(if (ask.stays) Str.chat_rewind_stays else Str.chat_rewind_closes),
                style = Lettering.fine, color = Hue.textDim,
            )
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(stringResource(Str.abort), onClick = close, modifier = Modifier.weight(1f), kind = ButtonKind.Quiet)
            Button(
                stringResource(if (running) Str.thread_backtracking else Str.thread_backtrack_go),
                onClick = go,
                modifier = Modifier.weight(1f),
                kind = ButtonKind.Main,
            )
        }
    }
}
