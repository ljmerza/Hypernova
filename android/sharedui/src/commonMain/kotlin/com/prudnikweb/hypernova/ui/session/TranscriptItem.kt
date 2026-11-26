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
import com.prudnikweb.hypernova.data.Ruling
import com.prudnikweb.hypernova.ui.chat.ApprovalBlock
import com.prudnikweb.hypernova.ui.chat.CommandOutputRow
import com.prudnikweb.hypernova.data.AreYouSure
import com.prudnikweb.hypernova.ui.chat.DiffCard
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.ui.LocalAppScope
import com.prudnikweb.hypernova.ui.LocalConfirm
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.ui.chat.MiniTerminal
import com.prudnikweb.hypernova.ui.chat.NoticeRow
import com.prudnikweb.hypernova.ui.Opener
import com.prudnikweb.hypernova.ui.chat.ResultRow
import com.prudnikweb.hypernova.data.Shortcut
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
internal fun TranscriptItem(hub: Station, sessionId: String, item: Post, modifier: Modifier, known: List<Shortcut>? = null, onMenu: ((Post) -> Unit)? = null) {
    val opener = LocalOpener.current
    val session = hub.chat(sessionId)
    val opening = remember(opener, session?.canOpenFolder) { RowOpening(opener, session?.canOpenFolder ?: true) }
    val codex = session?.codex == true
    when (item) {
        is Post.Mine -> OwnersItem(hub, item, modifier, known, onMenu, opening, opener, codex)
        is Post.Reply -> WithMessageMenu(item, onMenu) { menu ->
            AssistantMessage(item, modifier.then(menu), onPreview = opening.port, codex = codex)
        }
        is Post.Call -> ToolRow(item, modifier, onOpen = opening.fileFor(item.location), onPreview = opening.port)
        is Post.Shell -> MiniTerminal(item, modifier, onPreview = opening.port)
        is Post.Patch -> DiffCard(item, modifier, onOpen = opening.fileFor(item.location), onPreviewFile = opening.page)
        is Post.Permit -> ApprovalItem(hub, sessionId, item, modifier)
        is Post.Musing -> ThinkingRow(item, modifier)
        is Post.RoundEnd -> ResultRow(item, modifier)
        is Post.Alert -> if (item.invocation != null) CommandOutputRow(item.rowId, item.content, item.mood, modifier) else NoticeRow(item, modifier)
        is Post.WorkerCard -> AgentCard(item, onOpen = { id -> opener.agent(sessionId, id) }, modifier = modifier)
        is Post.PipelineCard -> WorkflowCard(item, onOpen = { id -> opener.agent(sessionId, id) }, modifier = modifier)
    }
}

@Composable
private fun OwnersItem(
    hub: Station, item: Post.Mine, modifier: Modifier, known: List<Shortcut>?, onMenu: ((Post) -> Unit)?,
    opening: RowOpening, opener: Opener, codex: Boolean,
) {
    val scope = LocalAppScope.current
    val toast = LocalToast.current
    val waitingId = item.pendingId
    val startNew: (() -> Unit)? = if (waitingId == null) null else {
        {
            scope.launch {
                val started = try {
                    hub.startFromPending(waitingId)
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
    val files = item.documents
    val sentFiles: (@Composable () -> Unit)? = if (files.isEmpty()) null else ({ SentFiles(files, hub, opening.sentFile) })
    WithMessageMenu(item, onMenu) { menu ->
        UserMessage(item, modifier.then(menu), known = known, files = sentFiles, onStartNew = startNew, codex = codex)
    }
}

@Composable
private fun ApprovalItem(hub: Station, sessionId: String, item: Post.Permit, modifier: Modifier) {
    val confirm = LocalConfirm.current
    val words = wordsNow()
    var sheet by remember(item.rowId) { mutableStateOf(false) }
    ApprovalBlock(
        item,
        onAnswer = { answer ->
            when {
                answer != Ruling.Remember -> hub.settle(sessionId, item, answer)
                item.alwaysRules.isNotEmpty() -> sheet = true
                else -> confirm(
                    AreYouSure(
                        heading = words.getString(Str.always_confirm_title),
                        mainText = words.getString(Str.always_means) + "\n\n" + item.subline,
                        intent = words.getString(Str.always_save),
                        risky = true,
                        onYes = { hub.settle(sessionId, item, Ruling.Remember) },
                    ),
                )
            }
        },
        modifier = modifier,
    )
    if (sheet && item.settled == null) {
        AlwaysSheet(
            item,
            onDismiss = { sheet = false },
            onSave = { saved ->
                sheet = false
                hub.settle(sessionId, item, saved)
            },
        )
    }
}
