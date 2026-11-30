// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.session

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
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.data.ChatCalls
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.ui.LocalAppScope
import com.prudnikweb.hypernova.ui.theme.LocalConsole
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.ui.chat.Markdown
import com.prudnikweb.hypernova.ui.message.MessageAction
import com.prudnikweb.hypernova.ui.message.MessageActionsBody
import com.prudnikweb.hypernova.ui.message.MessageLook
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.WentBack
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.data.WaitingEdit
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.chat.rememberChatClock
import com.prudnikweb.hypernova.ui.platform.rememberCopier
import com.prudnikweb.hypernova.ui.platform.rememberHaptics
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.console.strong
import com.prudnikweb.hypernova.ui.platform.wordsNow

/** What a rewind would stop on the server: nothing, a turn under way, or a question waiting for the owner. */
enum class RewindRunning { No, Working, Waiting }

/**
 * What the Rewind confirmation tells: the session [sessionId] goes back to before the message, losing [yours] of the
 * owner's messages and [replies] replies; [running] what it stops; [terminalCloses] the session's terminal or job
 * closes; [stays] the old session stays beside the new one.
 */
data class BacktrackAsk(
    val sessionId: String, val yours: Int, val replies: Int,
    val running: RewindRunning = RewindRunning.No, val terminalCloses: Boolean = false, val stays: Boolean = false,
)

/** The owner's words as a quote at the head of a new message, cut to about [max] characters. */
internal fun quoted(text: String, max: Int = 1200): String {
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
internal fun MessageMenu(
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
        WaitingMenu(hub, item, onDismiss, sessionId, onWaitingEdit)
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
            ink = HN.ink, muted = HN.inkMuted, faint = HN.inkDim, caution = HN.amber,
            rule = HN.line, pressed = HN.ink.copy(alpha = 0.08f),
            title = Type.body, body = Type.small, small = Type.small,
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
    val toast = LocalToast.current
    val clock = rememberChatClock()
    val openedAt = remember(item.rowId) { System.currentTimeMillis() }

    val author = when {
        item is Post.Mine -> stringResource(Str.you)
        sessionId?.let { hub.chat(it) }?.codex == true -> stringResource(Str.cx_agent_codex)
        else -> stringResource(Str.claude)
    }
    val time = sessionId?.let { hub.chatTimes(it).at(item.rowId) }?.let { clock.exact(strings, it, openedAt) }
    val preview = remember(item) {
        if (item is Post.Reply) plainWords(words).ifEmpty { words } else words
    }

    val actions = buildList {
        add(MessageAction(ActionId.COPY, stringResource(Str.chat_copy), { tint -> ChatIcon(ChatGlyph.Copy, color = tint) }))
        add(MessageAction(ActionId.QUOTE, stringResource(Str.chat_quote), { tint -> ChatIcon(ChatGlyph.Quote, color = tint) }))
        if (SharedUi.platform.input.menuTakesThePress) {
            add(MessageAction(ActionId.SELECT, stringResource(Str.chat_select), { tint -> ChatIcon(ChatGlyph.Select, color = tint) }))
        }
        if (rewind != null) {
            add(MessageAction(ActionId.REWIND, stringResource(Str.chat_rewind), { tint -> ChatIcon(ChatGlyph.Rewind, color = tint) }, caution = true))
        }
    }

    ChatSheet(title = stringResource(Str.chat_menu_title), onDismiss = onDismiss) {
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
                        copier.copy(strings.getString(Str.chat_copy), words)
                        if (!copier.saysCopied) toast(strings.getString(Str.chat_copied))
                        onDismiss()
                    }
                    ActionId.QUOTE -> {
                        onQuote(quoted(words))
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
    ChatSheet(title = stringResource(Str.chat_select), onDismiss = onDismiss) {
        HText(stringResource(Str.chat_select_hint), style = Type.small, color = HN.inkDim)
        Spacer(Modifier.height(12.dp))
        SelectionContainer {
            if (item is Post.Reply) {
                Markdown(words, color = HN.ink, streaming = item.stillComing)
            } else {
                HText(words, style = Type.body, color = HN.ink)
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Button(stringResource(Str.chat_close), onClick = onDismiss, kind = ButtonKind.Quiet)
        }
    }
}

@Composable
private fun RewindPage(item: Post, ask: BacktrackAsk, onRewound: (WentBack) -> Unit, onDismiss: () -> Unit) {
    val scope = LocalAppScope.current
    val toast = LocalToast.current
    val dismiss by rememberUpdatedState(onDismiss)
    val rewound by rememberUpdatedState(onRewound)
    var running by remember(item.rowId) { mutableStateOf(false) }
    val close = { if (!running) dismiss() }

    val go = go@{
        if (running) return@go
        running = true
        val sessionId = ask.sessionId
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

    ChatSheet(title = stringResource(Str.chat_rewind_title), onDismiss = close) {
        val room = Modifier.height(10.dp)
        HText(stringResource(Str.chat_rewind_title), style = Type.title, color = HN.ink)
        if (!ask.stays) {
            val stops = when (ask.running) {
                RewindRunning.Working -> stringResource(Str.chat_rewind_working)
                RewindRunning.Waiting -> stringResource(Str.chat_rewind_waiting)
                RewindRunning.No -> null
            }
            if (stops != null) {
                Spacer(room)
                HText(stops, style = Type.body, color = HN.amber)
            }
        }
        val yours = pluralStringResource(Plural.chat_rewind_yours, ask.yours, ask.yours)
        val lost = if (ask.replies > 0) {
            stringResource(Str.chat_rewind_both, yours, pluralStringResource(Plural.chat_rewind_replies, ask.replies, ask.replies))
        } else {
            yours
        }
        Spacer(room)
        HText(stringResource(Str.chat_rewind_body, lost), style = Type.body, color = HN.inkMuted)
        Spacer(room)
        HText(stringResource(Str.chat_rewind_files), style = Type.small, color = HN.amber)
        if (ask.stays || ask.terminalCloses) {
            Spacer(room)
            HText(
                stringResource(if (ask.stays) Str.chat_rewind_stays else Str.chat_rewind_closes),
                style = Type.small, color = HN.inkDim,
            )
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(stringResource(Str.cancel), onClick = close, modifier = Modifier.weight(1f), kind = ButtonKind.Quiet)
            Button(
                stringResource(if (running) Str.chat_rewinding else Str.chat_rewind_go),
                onClick = go,
                modifier = Modifier.weight(1f),
                kind = ButtonKind.Main,
            )
        }
    }
}
