package io.github.ljmerza.nebrio.ui.session

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import io.github.ljmerza.nebrio.ui.chat.ReplyBubble
import io.github.ljmerza.nebrio.ui.chat.CallRow
import io.github.ljmerza.nebrio.ui.chat.MineBubble
import io.github.ljmerza.nebrio.ui.chat.WorkerCard
import io.github.ljmerza.nebrio.data.Ruling
import io.github.ljmerza.nebrio.ui.chat.PermitBlock
import io.github.ljmerza.nebrio.ui.chat.ShortcutOutputRow
import io.github.ljmerza.nebrio.data.AreYouSure
import io.github.ljmerza.nebrio.ui.chat.PatchCard
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.Post
import io.github.ljmerza.nebrio.ui.LocalLifeScope
import io.github.ljmerza.nebrio.ui.LocalAffirm
import io.github.ljmerza.nebrio.ui.LocalLauncher
import io.github.ljmerza.nebrio.ui.LocalFlash
import io.github.ljmerza.nebrio.ui.chat.MiniTty
import io.github.ljmerza.nebrio.ui.chat.AlertRow
import io.github.ljmerza.nebrio.ui.Launcher
import io.github.ljmerza.nebrio.ui.chat.OutcomeRow
import io.github.ljmerza.nebrio.data.Shortcut
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.ui.chat.PonderRow
import io.github.ljmerza.nebrio.ui.chat.PipelineCard
import io.github.ljmerza.nebrio.ui.platform.wordsNow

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
