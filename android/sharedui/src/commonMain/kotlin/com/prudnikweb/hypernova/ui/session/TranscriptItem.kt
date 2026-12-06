package com.prudnikweb.hypernova.ui.session

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.ui.chat.ReplyBubble
import com.prudnikweb.hypernova.ui.chat.CallRow
import com.prudnikweb.hypernova.ui.chat.MineBubble
import com.prudnikweb.hypernova.ui.chat.WorkerCard
import com.prudnikweb.hypernova.data.Ruling
import com.prudnikweb.hypernova.ui.chat.PermitBlock
import com.prudnikweb.hypernova.ui.chat.ShortcutOutputRow
import com.prudnikweb.hypernova.data.AreYouSure
import com.prudnikweb.hypernova.ui.chat.PatchCard
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.LocalAffirm
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.chat.MiniTty
import com.prudnikweb.hypernova.ui.chat.AlertRow
import com.prudnikweb.hypernova.ui.Launcher
import com.prudnikweb.hypernova.ui.chat.OutcomeRow
import com.prudnikweb.hypernova.data.Shortcut
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.chat.PonderRow
import com.prudnikweb.hypernova.ui.chat.PipelineCard
import com.prudnikweb.hypernova.ui.platform.wordsNow

/**
 * Whether [path] may be a plan in an agent's folder, wherever that folder has moved: a `/plans/` folder in it and a
 * `.md` ending in any case. Only says a tap is worth trying; the server decides.
 */
internal fun mayBeAgentPlan(path: String): Boolean {
    val p = path.replace('\\', '/')
    return p.contains("/plans/") && p.endsWith(".md", ignoreCase = true)
}

/** What the rows of one session may open, from the app's [Launcher]. */
private class RowOpening(private val opener: Launcher, private val browsable: Boolean) {
    /** Opens a row's [path], or null where it can't be opened here. */
    fun fileFor(path: String?): ((String) -> Unit)? {
        if (path == null || !opener.opensFiles) return null
        return if (browsable || mayBeAgentPlan(path)) opener.document else null
    }

    /** Opens a sent file: wherever the app opens files. */
    val sentFile: ((String) -> Unit)? get() = if (opener.opensFiles) opener.document else null

    val port: (Int) -> Unit = { port -> opener.peek(null, port, "localhost:$port") }

    val page: (String) -> Unit = { path -> opener.peek(path, null, lastPart(path)) }
}

private fun lastPart(path: String): String {
    val trimmed = path.trimEnd('/', '\\')
    val cut = maxOf(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'))
    return trimmed.substring(cut + 1).ifEmpty { path }
}

/** An item drawn as what it is, for a session's chat or an agent's screen. */
@Composable
internal fun TranscriptPost(hub: Station, sessionId: String, item: Post, modifier: Modifier, known: List<Shortcut>? = null, onMenu: ((Post) -> Unit)? = null) {
    val opener = LocalLauncher.current
    val session = hub.chat(sessionId)
    val opening = remember(opener, session?.canOpenFolder) { RowOpening(opener, session?.canOpenFolder ?: true) }
    val codex = session?.codex == true
    when (item) {
        is Post.Mine -> OwnersItem(hub, item, modifier, known, onMenu, opening, opener, codex)
        is Post.Reply -> WithPostMenu(item, onMenu) { menu ->
            ReplyBubble(item, modifier.then(menu), onPreview = opening.port, codex = codex)
        }
        is Post.Call -> CallRow(item, modifier, onOpen = opening.fileFor(item.location), onPreview = opening.port)
        is Post.Shell -> MiniTty(item, modifier, onPreview = opening.port)
        is Post.Patch -> PatchCard(item, modifier, onOpen = opening.fileFor(item.location), onPreviewFile = opening.page)
        is Post.Permit -> ApprovalItem(hub, sessionId, item, modifier)
        is Post.Musing -> PonderRow(item, modifier)
        is Post.RoundEnd -> OutcomeRow(item, modifier)
        is Post.Alert -> if (item.invocation != null) ShortcutOutputRow(item.rowId, item.content, item.mood, modifier) else AlertRow(item, modifier)
        is Post.WorkerCard -> WorkerCard(item, onOpen = { id -> opener.agent(sessionId, id) }, modifier = modifier)
        is Post.PipelineCard -> PipelineCard(item, onOpen = { id -> opener.agent(sessionId, id) }, modifier = modifier)
    }
}

@Composable
private fun OwnersItem(
    hub: Station, item: Post.Mine, modifier: Modifier, known: List<Shortcut>?, onMenu: ((Post) -> Unit)?,
    opening: RowOpening, opener: Launcher, codex: Boolean,
) {
    val scope = LocalLifeScope.current
    val toast = LocalFlash.current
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
                    onSuccess = { id -> opener.moveChat(id) },
                    onFailure = { e -> toast(e.message ?: "") },
                )
            }
        }
    }
    val files = item.documents
    val sentFiles: (@Composable () -> Unit)? = if (files.isEmpty()) null else ({ DeliveredDocuments(files, hub, opening.sentFile) })
    WithPostMenu(item, onMenu) { menu ->
        MineBubble(item, modifier.then(menu), known = known, files = sentFiles, onStartNew = startNew, codex = codex)
    }
}

@Composable
private fun ApprovalItem(hub: Station, sessionId: String, item: Post.Permit, modifier: Modifier) {
    val confirm = LocalAffirm.current
    val words = wordsNow()
    var sheet by remember(item.rowId) { mutableStateOf(false) }
    PermitBlock(
        item,
        onAnswer = { answer ->
            when {
                answer != Ruling.Remember -> hub.settle(sessionId, item, answer)
                item.alwaysRules.isNotEmpty() -> sheet = true
                else -> confirm(
                    AreYouSure(
                        heading = words.getString(Str.always_confirm_title),
                        mainText = words.getString(Str.forever_means) + "\n\n" + item.subline,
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
