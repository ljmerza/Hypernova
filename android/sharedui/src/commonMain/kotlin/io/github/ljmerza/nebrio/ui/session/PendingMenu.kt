package io.github.ljmerza.nebrio.ui.session

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Prose
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.Post
import io.github.ljmerza.nebrio.ui.LocalLifeScope
import io.github.ljmerza.nebrio.ui.LocalLauncher
import io.github.ljmerza.nebrio.ui.LocalFlash
import io.github.ljmerza.nebrio.ui.components.LocalInMenuBox
import io.github.ljmerza.nebrio.ui.components.MenuSideMargin
import io.github.ljmerza.nebrio.data.Delivery
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.data.WaitingEdit
import io.github.ljmerza.nebrio.data.WaitingTooLate
import io.github.ljmerza.nebrio.ui.components.consoleCase
import io.github.ljmerza.nebrio.ui.platform.rememberCopier
import io.github.ljmerza.nebrio.ui.platform.stringResource
import io.github.ljmerza.nebrio.ui.chat.WaitingEditBody
import io.github.ljmerza.nebrio.ui.platform.wordsNow

/** A hub call's answer, with a thrown failure taken as a failed answer (a cancellation still cancels). */
private suspend fun <T> answerOf(call: suspend () -> Result<T>): Result<T> = try {
    call()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

/** Toasts a failure's message, except a [WaitingTooLate]: the chat already says the message went. */
private fun toastUnlessTooLate(toast: (String) -> Unit, failure: Throwable) {
    if (failure !is WaitingTooLate) toast(failure.message ?: "")
}

/** The room above a waiting message's head inside a menu box. */
private val BoxHeadTop = 8.dp

/** A waiting message's head: whose it is, over its words. */
@Composable
private fun PendingHead(you: String, words: String) {
    Prose(you, style = Lettering.caption, color = Hue.textDim)
    Prose(words, style = Lettering.fine, color = Hue.textMuted, maxLines = 3, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun PendingMenu(hub: Station, item: Post.Mine, onDismiss: () -> Unit, sessionId: String? = null, onEdit: (WaitingEdit) -> Unit = {}) {
    val scope = LocalLifeScope.current
    val toast = LocalFlash.current
    val opener = LocalLauncher.current
    val strings = wordsNow()
    val copier = rememberCopier()
    val edited by rememberUpdatedState(onEdit)
    val session = sessionId ?: ""

    ChatDrawer(title = stringResource(Str.thread_picker_heading), onDismiss = onDismiss, asMenu = true) {
        val you = consoleCase(stringResource(Str.user_self))
        if (LocalInMenuBox.current) {
            // In a menu box the head sits in from the box's edges as the rows do, a little below its top.
            Spacer(Modifier.height(BoxHeadTop))
            Row(Modifier.fillMaxWidth()) {
                Spacer(Modifier.width(MenuSideMargin))
                Column(Modifier.weight(1f)) { PendingHead(you, item.content) }
                Spacer(Modifier.width(MenuSideMargin))
            }
        } else {
            PendingHead(you, item.content)
        }
        Spacer(Modifier.height(12.dp))

        val waitingId = item.pendingId
        if (item.delivery == Delivery.ChatGone && waitingId != null) {
            DrawerAction(ChatMark.NewChat, stringResource(Str.pending_begin_fresh), onClick = {
                onDismiss()
                scope.launch {
                    answerOf { hub.startFromPending(waitingId) }.fold(
                        onSuccess = { opener.moveChat(it) },
                        onFailure = { toast(it.message ?: "") },
                    )
                }
            })
        }
        DrawerAction(ChatMark.Amend, stringResource(Str.pending_amend), onClick = {
            onDismiss()
            scope.launch {
                answerOf { hub.openWaitingEdit(session, item) }.fold(
                    onSuccess = { edited(it) },
                    onFailure = { toastUnlessTooLate(toast, it) },
                )
            }
        })
        DrawerAction(ChatMark.Duplicate, stringResource(Str.thread_clip), onClick = {
            copier.copy(strings.getString(Str.thread_clip), item.content)
            if (!copier.saysCopied) toast(strings.getString(Str.thread_clipped))
            onDismiss()
        })
        DrawerAction(ChatMark.Delete, stringResource(Str.pending_drop), color = Hue.alarm, onClick = {
            onDismiss()
            scope.launch {
                answerOf { hub.removeWaitingMessage(session, item) }.onFailure { toastUnlessTooLate(toast, it) }
            }
        })
    }
}

/** Whether an edit's sheet has settled it (saved or put back): then nothing more goes to the hub for it. */
private class EditSettled { var done = false }

@Composable
internal fun WaitingEditSheet(hub: Station, edit: WaitingEdit, onClose: () -> Unit) {
    // A new edit is a new sheet: nothing of the last one's carries over.
    key(edit) {
        val scope = LocalLifeScope.current
        val toast = LocalFlash.current
        val currentHub by rememberUpdatedState(hub)
        val close by rememberUpdatedState(onClose)
        val settled = remember { EditSettled() }

        // Taken off the screen without a Save or a Cancel: the message goes back as it was.
        DisposableEffect(Unit) {
            onDispose {
                if (!settled.done) {
                    settled.done = true
                    currentHub.cancelWaitingEdit(edit)
                }
            }
        }

        val cancel = {
            if (!settled.done) {
                settled.done = true
                currentHub.cancelWaitingEdit(edit)
                close()
            }
        }
        val save = { words: String ->
            if (!settled.done) {
                settled.done = true
                close()
                val hubNow = currentHub
                scope.launch {
                    answerOf { hubNow.saveWaitingEdit(edit, words) }.onFailure { toastUnlessTooLate(toast, it) }
                }
            }
        }

        ChatDrawer(title = stringResource(Str.pending_amend), onDismiss = cancel) {
            WaitingEditBody(edit, onSave = save, onCancel = cancel)
        }
    }
}
