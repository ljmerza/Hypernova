package com.prudnikweb.hypernova.ui.session

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.ui.chat.AssistantMessage
import com.prudnikweb.hypernova.ui.chat.ToolRow
import com.prudnikweb.hypernova.ui.chat.UserMessage
import com.prudnikweb.hypernova.ui.chat.AgentCard
import com.prudnikweb.hypernova.data.Answer
import com.prudnikweb.hypernova.ui.chat.ApprovalBlock
import com.prudnikweb.hypernova.ui.chat.CommandOutputRow
import com.prudnikweb.hypernova.data.Confirm
import com.prudnikweb.hypernova.ui.chat.DiffCard
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.ui.LocalAppScope
import com.prudnikweb.hypernova.ui.LocalConfirm
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.ui.chat.MiniTerminal
import com.prudnikweb.hypernova.ui.chat.NoticeRow
import com.prudnikweb.hypernova.ui.Opener
import com.prudnikweb.hypernova.ui.chat.ResultRow
import com.prudnikweb.hypernova.data.SlashCommand
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.chat.ThinkingRow
import com.prudnikweb.hypernova.ui.chat.WorkflowCard
import com.prudnikweb.hypernova.ui.platform.wordsNow

/**
 * Whether [path] may be a plan in an agent's folder, wherever that folder has moved: a `/plans/` folder in it and a
 * `.md` ending in any case. Only says a tap is worth trying; the server decides.
 */
internal fun mayBeAgentPlan(path: String): Boolean {
    val p = path.replace('\\', '/')
    return p.contains("/plans/") && p.endsWith(".md", ignoreCase = true)
}

/** What the rows of one session may open, from the app's [Opener]. */
private class RowOpening(private val opener: Opener, private val browsable: Boolean) {
    /** Opens a row's [path], or null where it can't be opened here. */
    fun fileFor(path: String?): ((String) -> Unit)? {
        if (path == null || !opener.opensFiles) return null
        return if (browsable || mayBeAgentPlan(path)) opener.file else null
    }

    /** Opens a sent file: wherever the app opens files. */
    val sentFile: ((String) -> Unit)? get() = if (opener.opensFiles) opener.file else null

    val port: (Int) -> Unit = { port -> opener.preview(null, port, "localhost:$port") }

    val page: (String) -> Unit = { path -> opener.preview(path, null, lastPart(path)) }
}

private fun lastPart(path: String): String {
    val trimmed = path.trimEnd('/', '\\')
    val cut = maxOf(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'))
    return trimmed.substring(cut + 1).ifEmpty { path }
}

/** An item drawn as what it is, for a session's chat or an agent's screen. */
@Composable
internal fun TranscriptItem(hub: Hub, sessionId: String, item: Item, modifier: Modifier, known: List<SlashCommand>? = null, onMenu: ((Item) -> Unit)? = null) {
    val opener = LocalOpener.current
    val session = hub.session(sessionId)
    val opening = remember(opener, session?.browsable) { RowOpening(opener, session?.browsable ?: true) }
    val codex = session?.codex == true
    when (item) {
        is Item.User -> OwnersItem(hub, item, modifier, known, onMenu, opening, opener, codex)
        is Item.Assistant -> WithMessageMenu(item, onMenu) { menu ->
            AssistantMessage(item, modifier.then(menu), onPreview = opening.port, codex = codex)
        }
        is Item.Tool -> ToolRow(item, modifier, onOpen = opening.fileFor(item.path), onPreview = opening.port)
        is Item.Terminal -> MiniTerminal(item, modifier, onPreview = opening.port)
        is Item.Diff -> DiffCard(item, modifier, onOpen = opening.fileFor(item.path), onPreviewFile = opening.page)
        is Item.Approval -> ApprovalItem(hub, sessionId, item, modifier)
        is Item.Thinking -> ThinkingRow(item, modifier)
        is Item.Result -> ResultRow(item, modifier)
        is Item.Notice -> if (item.command != null) CommandOutputRow(item.key, item.text, item.tone, modifier) else NoticeRow(item, modifier)
        is Item.AgentCard -> AgentCard(item, onOpen = { id -> opener.agent(sessionId, id) }, modifier = modifier)
        is Item.WorkflowCard -> WorkflowCard(item, onOpen = { id -> opener.agent(sessionId, id) }, modifier = modifier)
    }
}

@Composable
private fun OwnersItem(
    hub: Hub, item: Item.User, modifier: Modifier, known: List<SlashCommand>?, onMenu: ((Item) -> Unit)?,
    opening: RowOpening, opener: Opener, codex: Boolean,
) {
    val scope = LocalAppScope.current
    val toast = LocalToast.current
    val waitingId = item.waitingId
    val startNew: (() -> Unit)? = if (waitingId == null) null else {
        {
            scope.launch {
                val started = try {
                    hub.startFromWaiting(waitingId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
                started.fold(
                    onSuccess = { id -> opener.switchSession(id) },
                    onFailure = { e -> toast(e.message ?: "") },
                )
            }
        }
    }
    val files = item.files
    val sentFiles: (@Composable () -> Unit)? = if (files.isEmpty()) null else ({ SentFiles(files, hub, opening.sentFile) })
    WithMessageMenu(item, onMenu) { menu ->
        UserMessage(item, modifier.then(menu), known = known, files = sentFiles, onStartNew = startNew, codex = codex)
    }
}

@Composable
private fun ApprovalItem(hub: Hub, sessionId: String, item: Item.Approval, modifier: Modifier) {
    val confirm = LocalConfirm.current
    val words = wordsNow()
    var sheet by remember(item.key) { mutableStateOf(false) }
    ApprovalBlock(
        item,
        onAnswer = { answer ->
            when {
                answer != Answer.Always -> hub.answer(sessionId, item, answer)
                item.alwaysRules.isNotEmpty() -> sheet = true
                else -> confirm(
                    Confirm(
                        title = words.getString(Str.always_confirm_title),
                        body = words.getString(Str.always_means) + "\n\n" + item.detail,
                        action = words.getString(Str.always_save),
                        danger = true,
                        onConfirm = { hub.answer(sessionId, item, Answer.Always) },
                    ),
                )
            }
        },
        modifier = modifier,
    )
    if (sheet && item.resolved == null) {
        AlwaysSheet(
            item,
            onDismiss = { sheet = false },
            onSave = { saved ->
                sheet = false
                hub.answer(sessionId, item, saved)
            },
        )
    }
}
